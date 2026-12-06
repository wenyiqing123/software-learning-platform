from __future__ import annotations

import socket
import sys
import threading
from typing import Any, List, Sequence

from config import Settings


class NebulaRetriever:
    """Lazy adapter around the original project's NebulaDatabase implementation."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self._database = None
        self._parse_result = None
        self._lock = threading.RLock()

    def _ensure_database(self):
        if self._database is not None:
            return self._database

        # The original helper retries without reducing its retry counter when
        # ConnectionPool.init returns False. Fail fast before constructing it so
        # an unavailable graph does not leave an API worker spinning forever.
        try:
            with socket.create_connection(
                (self.settings.nebula_host, self.settings.nebula_port), timeout=2
            ):
                pass
        except OSError as exception:
            raise RuntimeError(
                f"NebulaGraph 未连接：{self.settings.nebula_host}:{self.settings.nebula_port}"
            ) from exception

        project_root = str(self.settings.project_root)
        if project_root not in sys.path:
            sys.path.insert(0, project_root)

        from nebula.NebulaDatabase import nebula_database, parse_Res

        self._parse_result = parse_Res
        self._database = nebula_database(
            account=self.settings.nebula_account,
            password=self.settings.nebula_password,
            ip=self.settings.nebula_host,
            port=self.settings.nebula_port,
            max_try=3,
        )
        return self._database

    def search(self, entity_name: str, relation: str | None, space_id: int) -> List[List[str]]:
        with self._lock:
            database = self._ensure_database()
            rows = database.search(entity_name=entity_name, relation=relation, space_id=space_id)
            return [self._clean_row(row) for row in rows]

    def list_entities(self, space_id: int) -> List[str]:
        with self._lock:
            database = self._ensure_database()
            database.use_space(space_id)
            result = database.session.execute(
                "MATCH (v:entity) RETURN v.entity.name AS name"
            )
            if not result.is_succeeded():
                raise RuntimeError(f"NebulaGraph 实体目录查询失败: {result.error_msg()}")

            rows = self._parse_result(result) if self._parse_result else []
            names = []
            seen = set()
            for row in rows:
                if not row:
                    continue
                name = str(row[0]).strip()
                if name and name not in seen:
                    seen.add(name)
                    names.append(name)
            return names

    def list_triples(self, space_id: int, limit: int = 5000) -> List[List[str]]:
        with self._lock:
            database = self._ensure_database()
            database.use_space(space_id)
            result = database.session.execute(
                f"MATCH (v1:entity)-[e:relation]->(v2:entity) "
                f"RETURN v1.entity.name AS s, e.name AS p, v2.entity.name AS o LIMIT {int(limit)}"
            )
            if not result.is_succeeded():
                raise RuntimeError(f"NebulaGraph 三元组目录查询失败: {result.error_msg()}")

            rows = self._parse_result(result) if self._parse_result else []
            triples: List[List[str]] = []
            for row in rows:
                cleaned = self._clean_row(row)
                if len(cleaned) >= 3:
                    triples.append(cleaned[:3])
            return triples

    def close(self) -> None:
        with self._lock:
            if self._database is not None:
                self._database.close()
                self._database = None

    @staticmethod
    def _clean_row(row: Sequence[Any]) -> List[str]:
        values = list(row)
        if len(values) < 3:
            return [str(value) for value in values]
        return [str(values[0]), str(values[1]), str(values[2])]
