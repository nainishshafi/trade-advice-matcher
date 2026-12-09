"""Flowable External Worker Topic Handlers with Max-3 Retry Circuit Breaker (FR-7.8)."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any

from opentelemetry import trace
from opentelemetry.trace.propagation.tracecontext import TraceContextTextMapPropagator

from app.privacy.fail_closed_verifier import FailClosedAbortError

MAX_RETRIES = 3
_PROPAGATOR = TraceContextTextMapPropagator()
_TRACER = trace.get_tracer("trade-ai-workers.flowable")


@dataclass(frozen=True)
class ExternalTask:
    """Locked Flowable External Worker task."""

    task_id: str
    topic_name: str
    trade_case_id: str
    variables: dict[str, Any] = field(default_factory=dict)
    retry_count: int = 0
    traceparent: str | None = None

    @classmethod
    def from_flowable_job(
        cls,
        job: dict[str, Any],
        max_retries: int = MAX_RETRIES,
    ) -> ExternalTask:
        """Build an ExternalTask from a Flowable /external-job-api/acquire/jobs item."""
        variables = {v["name"]: v.get("value") for v in (job.get("variables") or [])}
        return cls(
            task_id=str(job["id"]),
            topic_name=str(job.get("topicName", "")),
            trade_case_id=str(
                variables.get("trade_case_id") or variables.get("tradeCaseId") or ""
            ),
            variables=variables,
            retry_count=derive_retry_count(job, variables, max_retries=max_retries),
            traceparent=variables.get("traceparent"),
        )


def derive_retry_count(
    job: dict[str, Any],
    variables: dict[str, Any] | None = None,
    max_retries: int = MAX_RETRIES,
) -> int:
    """Derive elapsed retry count from Flowable's external-job ``retries`` field.

    Flowable decrements the top-level ``retries`` counter on ``/fail`` without
    mutating process ``variables``. When ``variables.get("retry_count")`` is
    absent or 0, compute ``max(0, max_retries - remaining_retries)`` so the
    max-3 circuit breaker reliably trips on the 3rd failure.
    """
    vars_dict = variables if variables is not None else {}
    raw_var_retry = vars_dict.get("retry_count")
    var_retry = int(raw_var_retry) if raw_var_retry is not None else 0
    if var_retry > 0:
        return var_retry

    remaining_retries = job.get("retries")
    if remaining_retries is not None:
        return max(0, max_retries - int(remaining_retries))

    return 0


class TaskStatus(StrEnum):
    COMPLETED = "COMPLETED"
    RETRY = "RETRY"
    EXCEPTION_QUEUE = "EXCEPTION_QUEUE"


@dataclass(frozen=True)
class TaskResult:
    """Outcome reported back to Flowable External Worker API."""

    task_id: str
    status: TaskStatus
    output_variables: dict[str, Any] = field(default_factory=dict)
    error_code: str | None = None
    error_message: str | None = None
    traceparent: str | None = None
    next_retry_count: int = 0
    preserved_partial_state: dict[str, Any] = field(default_factory=dict)


TopicHandlerFn = Callable[[ExternalTask], dict[str, Any]]


class TradeTaskHandler:
    """Dispatches Flowable topics with OTel traceparent propagation and max=3 circuit breaker."""

    def __init__(self, max_retries: int = MAX_RETRIES) -> None:
        self.max_retries = max_retries
        self._handlers: dict[str, TopicHandlerFn] = {}

    def register_topic(self, topic_name: str, fn: TopicHandlerFn) -> None:
        self._handlers[topic_name] = fn

    def handle_task(self, task: ExternalTask) -> TaskResult:
        """Execute a Flowable task inside an OTel span with max=3 circuit breaker."""
        carrier = {"traceparent": task.traceparent} if task.traceparent else {}
        ctx = _PROPAGATOR.extract(carrier=carrier)

        with _TRACER.start_as_current_span(
            f"flowable.topic.{task.topic_name}", context=ctx
        ) as span:
            span.set_attribute("trade_case_id", task.trade_case_id)
            span.set_attribute("flowable.topic", task.topic_name)
            span.set_attribute("flowable.retry_count", task.retry_count)

            out_carrier: dict[str, str] = {}
            _PROPAGATOR.inject(out_carrier)
            propagated_tp = out_carrier.get("traceparent", task.traceparent)

            # Circuit breaker pre-check
            if task.retry_count >= self.max_retries:
                return TaskResult(
                    task_id=task.task_id,
                    status=TaskStatus.EXCEPTION_QUEUE,
                    error_code="RETRY_EXHAUSTED",
                    error_message=(
                        f"Circuit breaker open: retry_count={task.retry_count} >= max={self.max_retries}"
                    ),
                    traceparent=propagated_tp,
                    next_retry_count=task.retry_count,
                    preserved_partial_state=dict(task.variables),
                )

            handler = self._handlers.get(task.topic_name)
            if handler is None:
                return TaskResult(
                    task_id=task.task_id,
                    status=TaskStatus.EXCEPTION_QUEUE,
                    error_code="UNKNOWN_TOPIC",
                    error_message=f"No handler registered for topic '{task.topic_name}'",
                    traceparent=propagated_tp,
                    next_retry_count=task.retry_count,
                    preserved_partial_state=dict(task.variables),
                )

            try:
                outputs = handler(task)
                return TaskResult(
                    task_id=task.task_id,
                    status=TaskStatus.COMPLETED,
                    output_variables=outputs,
                    traceparent=propagated_tp,
                    next_retry_count=task.retry_count,
                )
            except FailClosedAbortError as exc:
                # Privacy/security aborts never retry; route immediately to EXCEPTION_QUEUE
                span.record_exception(exc)
                return TaskResult(
                    task_id=task.task_id,
                    status=TaskStatus.EXCEPTION_QUEUE,
                    error_code="FAIL_CLOSED_PII_ABORT",
                    error_message=exc.reason,
                    traceparent=propagated_tp,
                    next_retry_count=task.retry_count,
                    preserved_partial_state=dict(task.variables),
                )
            except Exception as exc:  # noqa: BLE001
                span.record_exception(exc)
                next_retry = task.retry_count + 1
                if next_retry >= self.max_retries:
                    return TaskResult(
                        task_id=task.task_id,
                        status=TaskStatus.EXCEPTION_QUEUE,
                        error_code="RETRY_EXHAUSTED",
                        error_message=f"Exhausted {self.max_retries} attempts: {exc}",
                        traceparent=propagated_tp,
                        next_retry_count=next_retry,
                        preserved_partial_state=dict(task.variables),
                    )
                return TaskResult(
                    task_id=task.task_id,
                    status=TaskStatus.RETRY,
                    error_code="TRANSIENT_FAILURE",
                    error_message=str(exc),
                    traceparent=propagated_tp,
                    next_retry_count=next_retry,
                    preserved_partial_state=dict(task.variables),
                )
