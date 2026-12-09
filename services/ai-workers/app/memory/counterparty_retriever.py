"""Counterparty Semantic Memory Retriever (FR-7.1, FR-7.3, SP5-02).

Queries `counterparty_memory_hint` in PostgreSQL via `pgvector` HNSW cosine
distance (`<=>`), strictly filtering to 4-eyes-verified `status = 'ACTIVE'`
hints for the target `issuer_template_id`.
"""

from __future__ import annotations

from dataclasses import dataclass
import math
from typing import Any, Protocol


@dataclass(frozen=True)
class MemoryHint:
    """Verified ACTIVE layout/extraction hint retrieved from pgvector."""

    id: str
    issuer_template_id: str
    field_name: str
    hint_text: str
    similarity: float
    approved_by_checker_id: str


class CursorLike(Protocol):
    """Minimal DB cursor protocol for psycopg / mock test doubles."""

    def execute(self, query: str, params: tuple[Any, ...]) -> Any:
        ...

    def fetchall(self) -> list[tuple[Any, ...]]:
        ...


_HNSW_COSINE_SQL = """
SELECT
    id::text,
    issuer_template_id,
    field_name,
    hint_text,
    1.0 - (embedding <=> %s::vector) AS similarity,
    approved_by_checker_id
FROM counterparty_memory_hint
WHERE issuer_template_id = %s
  AND status = 'ACTIVE'
ORDER BY embedding <=> %s::vector ASC
LIMIT %s;
"""


class CounterpartyRetriever:
    """Retrieves top-K ACTIVE counterparty memory hints using pgvector HNSW."""

    def __init__(self, db_conn: Any) -> None:
        self.db_conn = db_conn

    @staticmethod
    def format_vector_literal(embedding: list[float]) -> str:
        """Format a float list as a pgvector literal `[x1,x2,...]`."""
        if not embedding:
            raise ValueError("Query embedding cannot be empty")
        if not all(math.isfinite(val) for val in embedding):
            raise ValueError("Query embedding must contain only finite numbers")
        return "[" + ",".join(f"{val:.8f}" for val in embedding) + "]"

    def retrieve_active_hints(
        self,
        issuer_template_id: str,
        query_embedding: list[float],
        top_k: int = 5,
        min_similarity: float = 0.0,
    ) -> list[MemoryHint]:
        """Fetch top-K ACTIVE hints for `issuer_template_id` ordered by cosine similarity."""
        if not issuer_template_id:
            return []
        if top_k <= 0:
            raise ValueError("top_k must be >= 1")

        vec_literal = self.format_vector_literal(query_embedding)
        params = (vec_literal, issuer_template_id, vec_literal, top_k)

        with self.db_conn.cursor() as cur:
            cur.execute(_HNSW_COSINE_SQL, params)
            rows = cur.fetchall()

        hints: list[MemoryHint] = []
        for row in rows:
            similarity = float(row[4])
            if similarity < min_similarity:
                continue
            hints.append(
                MemoryHint(
                    id=str(row[0]),
                    issuer_template_id=str(row[1]),
                    field_name=str(row[2]),
                    hint_text=str(row[3]),
                    similarity=similarity,
                    approved_by_checker_id=str(row[5]),
                )
            )
        return hints
