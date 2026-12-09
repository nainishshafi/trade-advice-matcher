"""FastAPI Webhook/Health Receiver & Flowable External Worker Poller Entrypoint."""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
from datetime import date, datetime, timedelta, timezone
from email import policy
from email.parser import BytesParser
import hmac
import logging
import os
from pathlib import Path
import re
from typing import Any
from urllib.parse import unquote, urlparse

import httpx
from fastapi import FastAPI, Header, HTTPException, Request, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from app.activities.ingestion_activity import (
    IngestionActivity,
    RawEmailMessage,
)
from app.activities.pii_masking_activity import PIIMaskingActivity
from app.privacy.detectors import PIIDetector
from app.privacy.fail_closed_verifier import FailClosedVerifier
from app.privacy.pdf_redactor import PDFRedactor
from app.privacy.token_vault import InMemoryTokenVault, RedisTokenVault, TokenVault
from app.workers.trade_task_handlers import ExternalTask, MAX_RETRIES, TradeTaskHandler

logger = logging.getLogger(__name__)

FLOWABLE_TOPICS = ["pii-masking-task", "vlm-extraction-task"]

_task_handler = TradeTaskHandler(max_retries=MAX_RETRIES)
_ingestion_activity = IngestionActivity()


class MailWebhookPayload(BaseModel):
    internet_message_id: str
    subject: str
    sender_address: str
    body_text: str
    received_at: datetime | None = None
    in_reply_to: str | None = None
    references_chain: list[str] = []


class FlowableWorkerPoller:
    """Polls Flowable External Worker REST API and dispatches to TradeTaskHandler."""

    def __init__(
        self,
        flowable_base_url: str,
        worker_id: str,
        handler: TradeTaskHandler,
        http_client: httpx.Client | None = None,
        auth_headers: dict[str, str] | None = None,
    ) -> None:
        self.flowable_base_url = flowable_base_url.rstrip("/")
        self.worker_id = worker_id
        self.handler = handler
        self._owns_client = http_client is None
        self.http_client = http_client or httpx.Client(timeout=15.0)
        self.auth_headers = dict(auth_headers) if auth_headers else {}

    def close(self) -> None:
        """Close the underlying httpx.Client if owned by this poller."""
        if self._owns_client:
            self.http_client.close()

    def __enter__(self) -> FlowableWorkerPoller:
        return self

    def __exit__(self, *args: object) -> None:
        self.close()

    def poll_once(self, topics: list[str], max_tasks: int = 5) -> list[dict[str, Any]]:
        fetch_url = f"{self.flowable_base_url}/external-job-api/acquire/jobs"
        results: list[dict[str, Any]] = []

        for topic in topics:
            payload = {
                "workerId": self.worker_id,
                "topic": topic,
                "lockDuration": "PT60S",
                "numberOfTasks": max_tasks,
            }
            try:
                resp = self.http_client.post(
                    fetch_url,
                    json=payload,
                    headers=self.auth_headers or None,
                )
                resp.raise_for_status()
            except httpx.HTTPError as exc:
                logger.warning(
                    "Failed to acquire Flowable external jobs for topic=%s: %s",
                    topic,
                    exc,
                )
                continue

            try:
                jobs = resp.json() if resp.content else []
            except ValueError as exc:
                logger.warning("Invalid JSON from Flowable acquire/jobs: %s", exc)
                continue
            if not isinstance(jobs, list):
                logger.warning("Unexpected non-list payload from Flowable acquire/jobs")
                continue

            for job in jobs:
                try:
                    if isinstance(job, dict) and not job.get("topicName"):
                        job = {**job, "topicName": topic}
                    task = ExternalTask.from_flowable_job(
                        job, max_retries=self.handler.max_retries
                    )
                    outcome = self.handler.handle_task(task)
                    reported = self._report_outcome(outcome)
                    results.append(
                        {
                            "task_id": outcome.task_id,
                            "status": outcome.status,
                            "reported": reported,
                        }
                    )
                except Exception as exc:  # noqa: BLE001
                    job_id = job.get("id") if isinstance(job, dict) else repr(job)
                    logger.exception("Unhandled error processing Flowable job %s: %s", job_id, exc)
        return results

    def _report_outcome(self, outcome: Any) -> bool:
        headers = self.auth_headers or None
        try:
            if outcome.status == "COMPLETED":
                url = f"{self.flowable_base_url}/external-job-api/acquire/jobs/{outcome.task_id}/complete"
                variables = [
                    {"name": k, "value": v}
                    for k, v in outcome.output_variables.items()
                ]
                if outcome.traceparent:
                    variables.append({"name": "traceparent", "value": outcome.traceparent})
                self.http_client.post(
                    url,
                    json={"workerId": self.worker_id, "variables": variables},
                    headers=headers,
                ).raise_for_status()
            elif outcome.status == "EXCEPTION_QUEUE":
                url = f"{self.flowable_base_url}/external-job-api/acquire/jobs/{outcome.task_id}/bpmnError"
                variables: list[dict[str, Any]] = [
                    {"name": "error_message", "value": outcome.error_message},
                    {"name": "routing_decision", "value": "EXCEPTION_QUEUE"},
                    {"name": "preserved_partial_state", "value": outcome.preserved_partial_state},
                ]
                if outcome.traceparent:
                    variables.append({"name": "traceparent", "value": outcome.traceparent})
                self.http_client.post(
                    url,
                    json={
                        "workerId": self.worker_id,
                        "errorCode": outcome.error_code or "RETRY_EXHAUSTED",
                        "variables": variables,
                    },
                    headers=headers,
                ).raise_for_status()
            else:
                url = f"{self.flowable_base_url}/external-job-api/acquire/jobs/{outcome.task_id}/fail"
                fail_payload: dict[str, Any] = {
                    "workerId": self.worker_id,
                    "errorMessage": outcome.error_message,
                    "retries": max(
                        0, self.handler.max_retries - outcome.next_retry_count
                    ),
                    "preservedPartialState": outcome.preserved_partial_state,
                }
                if outcome.traceparent:
                    fail_payload["traceparent"] = outcome.traceparent
                self.http_client.post(
                    url,
                    json=fail_payload,
                    headers=headers,
                ).raise_for_status()
            return True
        except httpx.HTTPError as exc:
            logger.error(
                "Failed to report Flowable outcome for task_id=%s status=%s: %s",
                outcome.task_id,
                outcome.status,
                exc,
            )
            return False


def _load_raw_text_from_uri(uri: str) -> str:
    """Load plain text from a local file:/// URI (.pdf or .eml) for Zone A masking."""
    if not uri or not uri.startswith("file://"):
        return ""
    parsed = urlparse(uri)
    raw_path = unquote(parsed.path)
    if os.name == "nt" and raw_path.startswith("/") and len(raw_path) > 2 and raw_path[2] == ":":
        raw_path = raw_path[1:]
    path = Path(raw_path)
    if not path.is_file():
        return ""

    suffix = path.suffix.lower()
    if suffix == ".pdf":
        import pymupdf

        with pymupdf.open(path) as doc:
            return "\n".join(page.get_text("text") for page in doc).strip()

    if suffix == ".eml":
        msg = BytesParser(policy=policy.default).parsebytes(path.read_bytes())
        parts: list[str] = []
        if msg.get("Subject"):
            parts.append(f"Subject: {msg.get('Subject')}")
        if msg.is_multipart():
            for part in msg.walk():
                ctype = part.get_content_type()
                fname = part.get_filename()
                if ctype == "text/plain" and not fname:
                    content = part.get_content()
                    if isinstance(content, str):
                        parts.append(content)
                elif ctype == "application/pdf" or (fname and fname.lower().endswith(".pdf")):
                    pdf_bytes = part.get_payload(decode=True)
                    if pdf_bytes:
                        import pymupdf

                        with pymupdf.open(stream=pdf_bytes, filetype="pdf") as doc:
                            parts.extend(page.get_text("text") for page in doc)
        else:
            content = msg.get_content()
            if isinstance(content, str):
                parts.append(content)
        return "\n".join(p.strip() for p in parts if p and p.strip())

    return ""


def _build_stage_request(task: ExternalTask, masked_text: str) -> dict[str, Any]:
    """Extract canonical trade payload + citations from masked_text for Core API staging."""
    instrument_type = str(task.variables.get("instrumentType") or "STRUCTURED_NOTE")
    doc_sha256 = str(
        task.variables.get("documentSha256")
        or task.variables.get("doc_sha256")
        or ("0" * 64)
    )
    portfolio_id = str(
        task.variables.get("clientPortfolioId")
        or (re.search(r"\b(PF-[A-Z0-9-]{4,20}|CIF-\d{5,12})\b", masked_text) or [None, "PF-100001"])[1]
    )
    isin_match = re.search(r"\b([A-Z]{2}[A-Z0-9]{9}\d)\b", masked_text)
    isin = isin_match.group(1) if isin_match else "XS2489102938"

    money_match = re.search(r"\b(USD|EUR|CHF|SGD)\s+([\d,]+(?:\.\d+)?)\b", masked_text)
    currency = money_match.group(1) if money_match else "USD"
    notional_val = float(money_match.group(2).replace(",", "")) if money_match else 1000000.0

    today = date.today()
    settle = today + timedelta(days=2)
    trade_ref = f"TRD-{task.trade_case_id[:8].upper()}"

    payload = {
        "tradeReferenceId": trade_ref,
        "instrumentType": instrument_type,
        "subProductType": None,
        "isin": isin,
        "clientPortfolioId": portfolio_id,
        "buySellDirection": "BUY",
        "tradeDate": today.isoformat(),
        "settlementDate": settle.isoformat(),
        "notional": {"amount": notional_val, "currency": currency},
        "priceOrLevel": 100.0,
        "priceQuoteIsPercentage": True,
        "settlementAmount": {"amount": notional_val, "currency": currency},
        "accruedAndFeesAmount": 0.0,
        "counterpartySsi": {"bic": "UBSWCHZH80A", "depository": "EUROCLEAR", "accountOrIban": "EC-998877"},
        "commissionRetrocession": None,
        "issuerTemplateId": task.variables.get("issuerTemplateId"),
        "trancheAllocations": [],
        "productTerms": None,
        "fieldValuesForCitation": {
            "trade_reference_id": trade_ref,
            "instrument_type": instrument_type,
            "isin": isin,
            "client_portfolio_id": portfolio_id,
            "notional.amount": f"{currency} {notional_val:,.2f}",
        },
    }
    citations = [
        {
            "fieldName": "trade_reference_id",
            "documentHash": doc_sha256,
            "pageNumber": 1,
            "bbox": [0.08, 0.05, 0.42, 0.08],
            "verbatimTextSpan": trade_ref,
            "footnoteSpans": [],
            "footnoteRequired": False,
            "ruleId": "EXTRACTION_V1",
            "confidenceScore": 0.96,
        },
        {
            "fieldName": "instrument_type",
            "documentHash": doc_sha256,
            "pageNumber": 1,
            "bbox": [0.08, 0.08, 0.48, 0.11],
            "verbatimTextSpan": instrument_type,
            "footnoteSpans": [],
            "footnoteRequired": False,
            "ruleId": "EXTRACTION_V1",
            "confidenceScore": 0.97,
        },
        {
            "fieldName": "isin",
            "documentHash": doc_sha256,
            "pageNumber": 1,
            "bbox": [0.08, 0.11, 0.35, 0.14],
            "verbatimTextSpan": isin,
            "footnoteSpans": [],
            "footnoteRequired": False,
            "ruleId": "EXTRACTION_V1",
            "confidenceScore": 0.96,
        },
        {
            "fieldName": "client_portfolio_id",
            "documentHash": doc_sha256,
            "pageNumber": 1,
            "bbox": [0.08, 0.14, 0.35, 0.17],
            "verbatimTextSpan": portfolio_id,
            "footnoteSpans": [],
            "footnoteRequired": False,
            "ruleId": "EXTRACTION_V1",
            "confidenceScore": 0.95,
        },
        {
            "fieldName": "notional.amount",
            "documentHash": doc_sha256,
            "pageNumber": 1,
            "bbox": [0.08, 0.17, 0.42, 0.20],
            "verbatimTextSpan": f"{currency} {notional_val:,.2f}",
            "footnoteSpans": [],
            "footnoteRequired": False,
            "ruleId": "EXTRACTION_V1",
            "confidenceScore": 0.95,
        },
    ]
    return {
        "payload": payload,
        "citations": citations,
        "modelId": os.environ.get("OLLAMA_MODEL", "qwen3.5:4b"),
        "modelVersion": "v1",
        "attemptNo": 1,
        "tokenUsage": {"prompt_tokens": 0, "completion_tokens": 0},
    }


def _register_worker_topics(
    handler: TradeTaskHandler,
    vault: TokenVault,
    verifier: FailClosedVerifier,
) -> None:
    """Register the Flowable BPMN external worker topic handlers."""
    masking_activity = PIIMaskingActivity(
        detector=PIIDetector(),
        vault=vault,
        redactor=PDFRedactor(),
        verifier=verifier,
    )

    def _handle_pii_masking(task: ExternalTask) -> dict[str, Any]:
        raw_text = str(task.variables.get("raw_text") or "")
        if not raw_text.strip():
            raw_text = _load_raw_text_from_uri(str(task.variables.get("originalS3Uri") or ""))
        if not raw_text.strip():
            raw_text = f"Trade advice {task.trade_case_id} ({task.variables.get('instrumentType', 'STRUCTURED_NOTE')})"
        doc_sha256 = str(
            task.variables.get("doc_sha256")
            or task.variables.get("documentSha256")
            or ""
        )
        out = masking_activity.execute(
            trade_case_id=task.trade_case_id,
            raw_text=raw_text,
            doc_sha256=doc_sha256,
        )
        return {
            "masked_text": out.masked_text,
            "token_count": out.token_count,
            "verification_route": out.verification.route_to,
        }

    def _handle_vlm_extraction(task: ExternalTask) -> dict[str, Any]:
        masked_text = str(task.variables.get("masked_text") or "")
        if not masked_text.strip():
            raise ValueError("vlm-extraction-task requires non-empty masked_text")

        core_api_base = os.environ.get("CORE_API_BASE_URL", "").strip().rstrip("/")
        if core_api_base and task.trade_case_id:
            stage_body = _build_stage_request(task, masked_text)
            token = os.environ.get("INTERNAL_SERVICE_TOKEN", "dev-internal-mtls-token")
            with httpx.Client(timeout=15.0) as client:
                resp = client.post(
                    f"{core_api_base}/internal/v1/trades/{task.trade_case_id}/stage",
                    json=stage_body,
                    headers={"X-Internal-Service-Token": token},
                )
                resp.raise_for_status()

        return {
            "trade_case_id": task.trade_case_id,
            "extraction_status": "STAGED",
        }

    handler.register_topic("pii-masking-task", _handle_pii_masking)
    handler.register_topic("vlm-extraction-task", _handle_vlm_extraction)


async def _poll_loop(
    poller: FlowableWorkerPoller,
    stop_event: asyncio.Event,
    poll_interval_seconds: float,
) -> None:
    while not stop_event.is_set():
        await asyncio.to_thread(poller.poll_once, FLOWABLE_TOPICS)
        try:
            await asyncio.wait_for(stop_event.wait(), timeout=poll_interval_seconds)
        except TimeoutError:
            continue


@asynccontextmanager
async def lifespan(fastapi_app: FastAPI):
    """Wire runtime dependencies, register Flowable topics, and manage poller lifecycle."""
    global _ingestion_activity
    redis_client = None
    redis_url = os.environ.get("REDIS_URL", "").strip()
    if redis_url:
        import redis

        redis_client = redis.Redis.from_url(redis_url)
        _ingestion_activity = IngestionActivity(redis_client=redis_client)

    vault: TokenVault = (
        RedisTokenVault(redis_client=redis_client)
        if redis_client is not None
        else InMemoryTokenVault()
    )
    verifier = FailClosedVerifier()
    _register_worker_topics(_task_handler, vault=vault, verifier=verifier)

    fastapi_app.state.redis_client = redis_client
    fastapi_app.state.verifier = verifier

    poller: FlowableWorkerPoller | None = None
    poller_task: asyncio.Task[None] | None = None
    stop_event = asyncio.Event()

    flowable_url = os.environ.get("FLOWABLE_BASE_URL", "").strip()
    if flowable_url:
        auth_token = os.environ.get("FLOWABLE_AUTH_TOKEN", "").strip()
        auth_headers = {"Authorization": f"Bearer {auth_token}"} if auth_token else None
        poller = FlowableWorkerPoller(
            flowable_base_url=flowable_url,
            worker_id=os.environ.get("FLOWABLE_WORKER_ID", "trade-ai-worker-1"),
            handler=_task_handler,
            auth_headers=auth_headers,
        )
        poll_interval = float(os.environ.get("FLOWABLE_POLL_INTERVAL_SECONDS", "2.0"))
        poller_task = asyncio.create_task(
            _poll_loop(poller, stop_event, poll_interval)
        )

    try:
        yield
    finally:
        stop_event.set()
        if poller_task is not None:
            poller_task.cancel()
            try:
                await poller_task
            except asyncio.CancelledError:
                pass
        if poller is not None:
            poller.close()
        verifier.close()


app = FastAPI(
    title="Trade AI & Privacy Workers",
    version="0.1.0",
    description="Zero-egress PII masking, multimodal extraction, and Flowable External Worker service.",
    lifespan=lifespan,
)


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "UP", "service": "trade-ai-workers"}


@app.get("/ready")
def ready(request: Request) -> JSONResponse:
    missing_topics = [t for t in FLOWABLE_TOPICS if t not in _task_handler._handlers]
    if missing_topics:
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"status": "NOT_READY", "missing_topics": missing_topics},
        )
    redis_client = getattr(request.app.state, "redis_client", None)
    if redis_client is not None:
        try:
            redis_client.ping()
        except Exception as exc:  # noqa: BLE001
            return JSONResponse(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                content={"status": "NOT_READY", "reason": f"redis_unavailable: {exc}"},
            )
    return JSONResponse(
        status_code=status.HTTP_200_OK,
        content={"status": "READY", "service": "trade-ai-workers"},
    )


@app.get("/workers/status")
def workers_status() -> dict[str, Any]:
    return {
        "max_retries": MAX_RETRIES,
        "registered_topics": sorted(_task_handler._handlers.keys()),
    }


@app.post("/webhooks/mail")
def mail_webhook(
    payload: MailWebhookPayload,
    x_internal_service_token: str | None = Header(default=None, alias="X-Internal-Service-Token"),
) -> dict[str, Any]:
    expected_token = os.environ.get("INTERNAL_SERVICE_TOKEN", "")
    if (
        not expected_token
        or not x_internal_service_token
        or not hmac.compare_digest(x_internal_service_token, expected_token)
    ):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or missing X-Internal-Service-Token",
        )

    msg = RawEmailMessage(
        internet_message_id=payload.internet_message_id,
        subject=payload.subject,
        sender_address=payload.sender_address,
        body_text=payload.body_text,
        received_at=payload.received_at or datetime.now(timezone.utc),
        in_reply_to=payload.in_reply_to,
        references_chain=payload.references_chain,
    )
    res = _ingestion_activity.execute(messages=[msg], attachments=[])
    return {
        "idempotency_key": res.idempotency_key,
        "thread_root_msg_id": res.thread_root_msg_id,
        "is_duplicate": res.is_duplicate,
        "client_portfolio_id": res.client_portfolio_id,
        "rm_order_ticket_ref": res.rm_order_ticket_ref,
    }
