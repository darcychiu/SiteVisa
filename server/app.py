import asyncio
import base64
import hashlib
import hmac
import io
import json
import os
import shutil
import sqlite3
import threading
import time
import urllib.parse
import uuid
from contextlib import asynccontextmanager
from typing import Any

from fastapi import Depends, FastAPI, File, HTTPException, Query, Request, UploadFile, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, Response
from PIL import Image, ImageOps

from docx_export import build_docx, build_process_docx, parse_chainage


def _load_dotenv(path: str):
    if not os.path.exists(path):
        return
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            k = k.strip()
            v = v.strip().strip('"').strip("'")
            if k and k not in os.environ:
                os.environ[k] = v


_BASE_DIR = os.path.dirname(os.path.abspath(__file__))
_load_dotenv(os.path.join(_BASE_DIR, ".env"))

DATA_DIR = os.getenv("SITEVISA_DATA_DIR", os.path.join(_BASE_DIR, "data"))
PHOTO_DIR = os.path.join(DATA_DIR, "photos")
THUMB_DIR = os.path.join(DATA_DIR, "thumbs")
DB_PATH = os.path.join(DATA_DIR, "sitevisa.db")
STATIC_DIR = os.path.join(_BASE_DIR, "static")

MEMBER_PASSCODE = os.getenv("SITEVISA_MEMBER_PASSCODE", "")
ADMIN_PASSCODE = os.getenv("SITEVISA_ADMIN_PASSCODE", "")
ADMIN_NAME = os.getenv("SITEVISA_ADMIN_NAME", "Admin")
TOKEN_SECRET = os.getenv("SITEVISA_TOKEN_SECRET", "sitevisa-dev-secret").encode("utf-8")

os.makedirs(PHOTO_DIR, exist_ok=True)
os.makedirs(THUMB_DIR, exist_ok=True)

_db_lock = threading.Lock()


def _conn() -> sqlite3.Connection:
    c = sqlite3.connect(DB_PATH, check_same_thread=False)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA journal_mode=WAL")
    c.execute("PRAGMA synchronous=NORMAL")
    c.execute("PRAGMA busy_timeout=10000")
    return c


def _init_db():
    with _db_lock:
        c = _conn()
        try:
            c.executescript(
                """
                CREATE TABLE IF NOT EXISTS meta (
                    key TEXT PRIMARY KEY,
                    val TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS projects (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    config_json TEXT NOT NULL DEFAULT '{}',
                    created_at INTEGER NOT NULL,
                    created_by TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT NOT NULL DEFAULT '',
                    deleted_at INTEGER,
                    seq INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS sections (
                    id TEXT PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    visa_type TEXT NOT NULL DEFAULT '',
                    direction TEXT NOT NULL DEFAULT '上行',
                    start_km TEXT NOT NULL DEFAULT '',
                    end_km TEXT NOT NULL DEFAULT '',
                    remark TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    created_by TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT NOT NULL DEFAULT '',
                    deleted_at INTEGER,
                    seq INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS records (
                    id TEXT PRIMARY KEY,
                    section_id TEXT NOT NULL,
                    visa_type TEXT NOT NULL DEFAULT '',
                    disease_type TEXT NOT NULL DEFAULT '',
                    direction TEXT NOT NULL DEFAULT '',
                    chainage TEXT NOT NULL DEFAULT '',
                    part TEXT NOT NULL DEFAULT '',
                    quantity TEXT NOT NULL DEFAULT '',
                    method TEXT NOT NULL DEFAULT '',
                    remark TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    created_by TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT NOT NULL DEFAULT '',
                    deleted_at INTEGER,
                    seq INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS process_records (
                    id TEXT PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    process_name TEXT NOT NULL DEFAULT '',
                    direction TEXT NOT NULL DEFAULT '',
                    start_chainage TEXT NOT NULL DEFAULT '',
                    end_chainage TEXT NOT NULL DEFAULT '',
                    part TEXT NOT NULL DEFAULT '',
                    work_date TEXT NOT NULL DEFAULT '',
                    remark TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    created_by TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT NOT NULL DEFAULT '',
                    deleted_at INTEGER,
                    seq INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS photos (
                    id TEXT PRIMARY KEY,
                    record_id TEXT NOT NULL,
                    type TEXT NOT NULL DEFAULT '',
                    file_name TEXT NOT NULL DEFAULT '',
                    taken_at INTEGER NOT NULL,
                    uploaded_by TEXT NOT NULL DEFAULT '',
                    has_file INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    deleted_at INTEGER,
                    seq INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS shared_config (
                    key TEXT PRIMARY KEY,
                    value_json TEXT NOT NULL,
                    updated_at INTEGER NOT NULL,
                    updated_by TEXT NOT NULL DEFAULT '',
                    seq INTEGER NOT NULL
                );
                INSERT OR IGNORE INTO meta (key, val) VALUES ('seq', '0');
                """
            )
            p_cols = {r["name"] for r in c.execute("PRAGMA table_info(projects)").fetchall()}
            if "config_json" not in p_cols:
                c.execute("ALTER TABLE projects ADD COLUMN config_json TEXT NOT NULL DEFAULT '{}'")
            r_cols = {r["name"] for r in c.execute("PRAGMA table_info(records)").fetchall()}
            if "part" not in r_cols:
                c.execute("ALTER TABLE records ADD COLUMN part TEXT NOT NULL DEFAULT ''")
            pr_cols = {r["name"] for r in c.execute("PRAGMA table_info(process_records)").fetchall()}
            if "part" not in pr_cols:
                c.execute("ALTER TABLE process_records ADD COLUMN part TEXT NOT NULL DEFAULT ''")
            # 迁移旧照片标签：铣刨前/处治前 -> 处置前，铣刨后/处治 -> 处置
            now_mig = int(time.time() * 1000)
            mig_p1 = c.execute("SELECT id FROM photos WHERE type IN ('铣刨前', '处治前')").fetchall()
            mig_p2 = c.execute("SELECT id FROM photos WHERE type IN ('铣刨后', '处治')").fetchall()
            if mig_p1 or mig_p2:
                seq_mig = int(c.execute("SELECT val FROM meta WHERE key='seq'").fetchone()["val"])
                for row_p in mig_p1:
                    seq_mig += 1
                    c.execute("UPDATE photos SET type='处置前', updated_at=?, seq=? WHERE id=?", (now_mig, seq_mig, row_p["id"]))
                for row_p in mig_p2:
                    seq_mig += 1
                    c.execute("UPDATE photos SET type='处置', updated_at=?, seq=? WHERE id=?", (now_mig, seq_mig, row_p["id"]))
                c.execute("INSERT OR REPLACE INTO meta (key, val) VALUES ('seq', ?)", (str(seq_mig),))
            cfg_row = c.execute("SELECT value_json FROM shared_config WHERE key='dicts'").fetchone()
            if cfg_row:
                try:
                    dicts_obj = json.loads(cfg_row["value_json"])
                    pt = dicts_obj.get("photoTypes")
                    if isinstance(pt, list) and any(x in ("铣刨前", "铣刨后", "处治前", "处治") for x in pt):
                        new_pt = list(dict.fromkeys(
                            "处置前" if x in ("铣刨前", "处治前") else ("处置" if x in ("铣刨后", "处治") else x)
                            for x in pt
                        ))
                        dicts_obj["photoTypes"] = new_pt
                        seq_mig = int(c.execute("SELECT val FROM meta WHERE key='seq'").fetchone()["val"]) + 1
                        c.execute("INSERT OR REPLACE INTO meta (key, val) VALUES ('seq', ?)", (str(seq_mig),))
                        c.execute(
                            "UPDATE shared_config SET value_json=?, updated_at=?, seq=? WHERE key='dicts'",
                            (json.dumps(dicts_obj, ensure_ascii=False), now_mig, seq_mig),
                        )
                except Exception:
                    pass
            c.commit()
        finally:
            c.close()


def _next_seq(c: sqlite3.Connection) -> int:
    row = c.execute("SELECT val FROM meta WHERE key='seq'").fetchone()
    nxt = (int(row["val"]) if row else 0) + 1
    c.execute("INSERT OR REPLACE INTO meta (key, val) VALUES ('seq', ?)", (str(nxt),))
    return nxt


def _current_seq(c: sqlite3.Connection) -> int:
    row = c.execute("SELECT val FROM meta WHERE key='seq'").fetchone()
    return int(row["val"]) if row else 0


# ---------------- Token Auth ----------------
def _b64e(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).decode("ascii").rstrip("=")


def _b64d(s: str) -> bytes:
    pad = "=" * (-len(s) % 4)
    return base64.urlsafe_b64decode(s + pad)


def issue_token(name: str, role: str) -> str:
    payload = {"name": name, "role": role, "exp": int(time.time()) + 30 * 86400}
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    p_b64 = _b64e(raw)
    sig = hmac.new(TOKEN_SECRET, p_b64.encode("ascii"), hashlib.sha256).digest()
    return f"{p_b64}.{_b64e(sig)}"


def verify_token(token: str) -> dict[str, Any]:
    try:
        p_b64, sig_b64 = token.split(".", 1)
        expected = hmac.new(TOKEN_SECRET, p_b64.encode("ascii"), hashlib.sha256).digest()
        if not hmac.compare_digest(_b64e(expected), sig_b64):
            raise ValueError("bad signature")
        payload = json.loads(_b64d(p_b64).decode("utf-8"))
        if payload.get("exp", 0) < int(time.time()):
            raise ValueError("expired")
        return {"name": str(payload["name"]), "role": str(payload["role"])}
    except Exception:
        raise HTTPException(status_code=401, detail="登录状态已失效，请重新登录")


def current_user(request: Request, token: str | None = Query(default=None)) -> dict[str, Any]:
    auth = request.headers.get("Authorization", "")
    raw = auth[7:].strip() if auth.startswith("Bearer ") else (token or "").strip()
    if not raw:
        raise HTTPException(status_code=401, detail="未登录")
    return verify_token(raw)


# ---------------- WebSocket Hub ----------------
class WsHub:
    def __init__(self):
        self.clients: set[WebSocket] = set()
        self.loop: asyncio.AbstractEventLoop | None = None

    async def connect(self, ws: WebSocket):
        await ws.accept()
        self.clients.add(ws)

    def disconnect(self, ws: WebSocket):
        self.clients.discard(ws)

    async def _broadcast_async(self, msg: str):
        dead = []
        for ws in list(self.clients):
            try:
                await ws.send_text(msg)
            except Exception:
                dead.append(ws)
        for ws in dead:
            self.clients.discard(ws)

    def notify(self, seq: int, by: str):
        if not self.loop or not self.clients:
            return
        msg = json.dumps({"type": "sync", "seq": seq, "by": by}, ensure_ascii=False)
        asyncio.run_coroutine_threadsafe(self._broadcast_async(msg), self.loop)


hub = WsHub()


@asynccontextmanager
async def lifespan(app: FastAPI):
    _init_db()
    hub.loop = asyncio.get_running_loop()
    yield


app = FastAPI(title="ZhuJi Server", version="2.3.0", lifespan=lifespan)


@app.get("/api/health")
def health():
    return {"ok": True, "version": "2.3.0"}


def _dir_size(path: str) -> tuple[int, int]:
    total = 0
    count = 0
    if os.path.isdir(path):
        for entry in os.scandir(path):
            try:
                if entry.is_file():
                    total += entry.stat().st_size
                    count += 1
            except OSError:
                pass
    return count, total


@app.get("/api/storage")
def storage_stats(user: dict[str, Any] = Depends(current_user)):
    photo_count, photo_bytes = _dir_size(PHOTO_DIR)
    _, thumb_bytes = _dir_size(THUMB_DIR)
    db_bytes = 0
    for suffix in ("", "-wal", "-shm"):
        fp = DB_PATH + suffix
        if os.path.exists(fp):
            try:
                db_bytes += os.path.getsize(fp)
            except OSError:
                pass
    app_used = photo_bytes + thumb_bytes + db_bytes
    du = shutil.disk_usage(DATA_DIR)
    return {
        "photoCount": photo_count,
        "photoBytes": photo_bytes,
        "thumbBytes": thumb_bytes,
        "dbBytes": db_bytes,
        "appUsedBytes": app_used,
        "diskTotalBytes": du.total,
        "diskUsedBytes": du.used,
        "diskFreeBytes": du.free,
    }


@app.post("/api/auth/login")
async def login(request: Request):
    body = await request.json()
    name = str(body.get("name", "") or "").strip()
    passcode = str(body.get("passcode", "") or "").strip()
    if not passcode:
        raise HTTPException(status_code=400, detail="请输入口令")

    if ADMIN_PASSCODE and passcode == ADMIN_PASSCODE:
        if not name:
            name = ADMIN_NAME
        elif name != ADMIN_NAME:
            raise HTTPException(status_code=401, detail="管理员姓名与口令不匹配")
        role = "admin"
    elif MEMBER_PASSCODE and passcode == MEMBER_PASSCODE:
        if not name:
            raise HTTPException(status_code=400, detail="请输入您的姓名")
        if ADMIN_NAME and name == ADMIN_NAME:
            raise HTTPException(status_code=401, detail="该姓名为管理员，请使用管理员口令登录")
        role = "member"
    else:
        raise HTTPException(status_code=401, detail="口令错误")

    return {"token": issue_token(name, role), "name": name, "role": role}


@app.get("/api/auth/me")
def me(user: dict[str, Any] = Depends(current_user)):
    return user


def _can_delete(created_by: str, user: dict[str, Any]) -> bool:
    if user["role"] == "admin":
        return True
    if not created_by or created_by == user["name"]:
        return True
    return False


def _row_to_project(r: sqlite3.Row) -> dict[str, Any]:
    raw_cfg = r["config_json"] if "config_json" in r.keys() and r["config_json"] else "{}"
    try:
        cfg = json.loads(raw_cfg) if isinstance(raw_cfg, str) else {}
    except Exception:
        cfg = {}
    return {
        "id": r["id"],
        "name": r["name"],
        "typesConfigured": bool(cfg.get("typesConfigured", False)),
        "selectedDiseases": cfg.get("selectedDiseases"),
        "selectedProcesses": cfg.get("selectedProcesses"),
        "createdAt": r["created_at"],
        "createdBy": r["created_by"],
        "updatedAt": r["updated_at"],
        "updatedBy": r["updated_by"],
        "deletedAt": r["deleted_at"],
        "seq": r["seq"],
    }


def _row_to_section(r: sqlite3.Row) -> dict[str, Any]:
    return {
        "id": r["id"],
        "projectId": r["project_id"],
        "visaType": r["visa_type"],
        "direction": r["direction"],
        "startKm": r["start_km"],
        "endKm": r["end_km"],
        "remark": r["remark"],
        "createdAt": r["created_at"],
        "createdBy": r["created_by"],
        "updatedAt": r["updated_at"],
        "updatedBy": r["updated_by"],
        "deletedAt": r["deleted_at"],
        "seq": r["seq"],
    }


def _row_to_record(r: sqlite3.Row) -> dict[str, Any]:
    return {
        "id": r["id"],
        "sectionId": r["section_id"],
        "visaType": r["visa_type"],
        "diseaseType": r["disease_type"],
        "direction": r["direction"],
        "chainage": r["chainage"],
        "part": r["part"] if "part" in r.keys() else "",
        "quantity": r["quantity"],
        "method": r["method"],
        "remark": r["remark"],
        "createdAt": r["created_at"],
        "createdBy": r["created_by"],
        "updatedAt": r["updated_at"],
        "updatedBy": r["updated_by"],
        "deletedAt": r["deleted_at"],
        "seq": r["seq"],
    }


def _row_to_photo(r: sqlite3.Row) -> dict[str, Any]:
    return {
        "id": r["id"],
        "recordId": r["record_id"],
        "type": r["type"],
        "fileName": r["file_name"],
        "takenAt": r["taken_at"],
        "uploadedBy": r["uploaded_by"],
        "hasFile": bool(r["has_file"]),
        "updatedAt": r["updated_at"],
        "deletedAt": r["deleted_at"],
        "seq": r["seq"],
    }


def _row_to_process_record(r: sqlite3.Row) -> dict[str, Any]:
    return {
        "id": r["id"],
        "projectId": r["project_id"],
        "processName": r["process_name"],
        "direction": r["direction"],
        "startChainage": r["start_chainage"],
        "endChainage": r["end_chainage"],
        "part": r["part"] if "part" in r.keys() else "",
        "workDate": r["work_date"],
        "remark": r["remark"],
        "createdAt": r["created_at"],
        "createdBy": r["created_by"],
        "updatedAt": r["updated_at"],
        "updatedBy": r["updated_by"],
        "deletedAt": r["deleted_at"],
        "seq": r["seq"],
    }


@app.get("/api/sync/pull")
def sync_pull(since: int = Query(default=0, ge=0), user: dict[str, Any] = Depends(current_user)):
    c = _conn()
    try:
        latest = _current_seq(c)
        del_filter = " AND deleted_at IS NULL" if since == 0 else ""
        projects = [_row_to_project(r) for r in c.execute(f"SELECT * FROM projects WHERE seq > ?{del_filter} ORDER BY seq", (since,))]
        sections = [_row_to_section(r) for r in c.execute(f"SELECT * FROM sections WHERE seq > ?{del_filter} ORDER BY seq", (since,))]
        records = [_row_to_record(r) for r in c.execute(f"SELECT * FROM records WHERE seq > ?{del_filter} ORDER BY seq", (since,))]
        process_records = [_row_to_process_record(r) for r in c.execute(f"SELECT * FROM process_records WHERE seq > ?{del_filter} ORDER BY seq", (since,))]
        photos = [_row_to_photo(r) for r in c.execute(f"SELECT * FROM photos WHERE seq > ?{del_filter} ORDER BY seq", (since,))]
        configs = []
        for r in c.execute("SELECT * FROM shared_config WHERE seq > ? ORDER BY seq", (since,)):
            configs.append({
                "key": r["key"],
                "value": json.loads(r["value_json"]),
                "updatedAt": r["updated_at"],
                "updatedBy": r["updated_by"],
                "seq": r["seq"],
            })
        return {
            "latestSeq": latest,
            "projects": projects,
            "sections": sections,
            "records": records,
            "processRecords": process_records,
            "photos": photos,
            "configs": configs,
        }
    finally:
        c.close()


@app.post("/api/sync/push")
async def sync_push(request: Request, user: dict[str, Any] = Depends(current_user)):
    body = await request.json()
    now_ms = int(time.time() * 1000)
    rejected: list[dict[str, str]] = []
    changed = False

    with _db_lock:
        c = _conn()
        try:
            for p in body.get("projects") or []:
                pid = str(p.get("id", "")).strip()
                if not pid:
                    continue
                ex = c.execute("SELECT * FROM projects WHERE id=?", (pid,)).fetchone()
                del_at = p.get("deletedAt")
                upd_at = int(p.get("updatedAt") or now_ms)
                if del_at is not None and ex is not None and not _can_delete(ex["created_by"], user):
                    rejected.append({"type": "project", "id": pid, "reason": "仅管理员或创建人可删除项目"})
                    continue
                if ex is None or upd_at > ex["updated_at"]:
                    created_by = (ex["created_by"] if ex and ex["created_by"] else str(p.get("createdBy") or user["name"]))
                    updated_by = str(p.get("updatedBy") or user["name"])
                    ex_cfg: dict[str, Any] = {}
                    if ex is not None and "config_json" in ex.keys() and ex["config_json"]:
                        try:
                            ex_cfg = json.loads(ex["config_json"])
                        except Exception:
                            ex_cfg = {}
                    new_cfg = dict(ex_cfg)
                    if "typesConfigured" in p:
                        new_cfg["typesConfigured"] = bool(p.get("typesConfigured"))
                    if "selectedDiseases" in p:
                        new_cfg["selectedDiseases"] = p.get("selectedDiseases")
                    if "selectedProcesses" in p:
                        new_cfg["selectedProcesses"] = p.get("selectedProcesses")
                    cfg_json_str = json.dumps(new_cfg, ensure_ascii=False)
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO projects (id, name, config_json, created_at, created_by, updated_at, updated_by, deleted_at, seq)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET
                            name=excluded.name,
                            config_json=excluded.config_json,
                            created_by=excluded.created_by,
                            updated_at=excluded.updated_at,
                            updated_by=excluded.updated_by,
                            deleted_at=excluded.deleted_at,
                            seq=excluded.seq
                        """,
                        (
                            pid,
                            str(p.get("name", "")),
                            cfg_json_str,
                            int(p.get("createdAt") or (ex["created_at"] if ex else now_ms)),
                            created_by,
                            upd_at,
                            updated_by,
                            int(del_at) if del_at is not None else None,
                            seq,
                        ),
                    )
                    changed = True

            for s in body.get("sections") or []:
                sid = str(s.get("id", "")).strip()
                if not sid:
                    continue
                ex = c.execute("SELECT * FROM sections WHERE id=?", (sid,)).fetchone()
                del_at = s.get("deletedAt")
                upd_at = int(s.get("updatedAt") or now_ms)
                if del_at is not None and ex is not None and not _can_delete(ex["created_by"], user):
                    rejected.append({"type": "section", "id": sid, "reason": "仅管理员或创建人可删除段落"})
                    continue
                if ex is None or upd_at > ex["updated_at"]:
                    created_by = (ex["created_by"] if ex and ex["created_by"] else str(s.get("createdBy") or user["name"]))
                    updated_by = str(s.get("updatedBy") or user["name"])
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO sections (id, project_id, visa_type, direction, start_km, end_km, remark,
                                              created_at, created_by, updated_at, updated_by, deleted_at, seq)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET
                            project_id=excluded.project_id,
                            visa_type=excluded.visa_type,
                            direction=excluded.direction,
                            start_km=excluded.start_km,
                            end_km=excluded.end_km,
                            remark=excluded.remark,
                            created_by=excluded.created_by,
                            updated_at=excluded.updated_at,
                            updated_by=excluded.updated_by,
                            deleted_at=excluded.deleted_at,
                            seq=excluded.seq
                        """,
                        (
                            sid,
                            str(s.get("projectId", "")),
                            str(s.get("visaType", "")),
                            str(s.get("direction", "")),
                            str(s.get("startKm", "")),
                            str(s.get("endKm", "")),
                            str(s.get("remark", "")),
                            int(s.get("createdAt") or (ex["created_at"] if ex else now_ms)),
                            created_by,
                            upd_at,
                            updated_by,
                            int(del_at) if del_at is not None else None,
                            seq,
                        ),
                    )
                    changed = True

            for r in body.get("records") or []:
                rid = str(r.get("id", "")).strip()
                if not rid:
                    continue
                ex = c.execute("SELECT * FROM records WHERE id=?", (rid,)).fetchone()
                del_at = r.get("deletedAt")
                upd_at = int(r.get("updatedAt") or now_ms)
                if del_at is not None and ex is not None and not _can_delete(ex["created_by"], user):
                    rejected.append({"type": "record", "id": rid, "reason": "仅管理员或创建人可删除记录"})
                    continue
                if ex is None or upd_at > ex["updated_at"]:
                    created_by = (ex["created_by"] if ex and ex["created_by"] else str(r.get("createdBy") or user["name"]))
                    updated_by = str(r.get("updatedBy") or user["name"])
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO records (id, section_id, visa_type, disease_type, direction, chainage,
                                             part, quantity, method, remark, created_at, created_by,
                                             updated_at, updated_by, deleted_at, seq)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET
                            section_id=excluded.section_id,
                            visa_type=excluded.visa_type,
                            disease_type=excluded.disease_type,
                            direction=excluded.direction,
                            chainage=excluded.chainage,
                            part=excluded.part,
                            quantity=excluded.quantity,
                            method=excluded.method,
                            remark=excluded.remark,
                            created_by=excluded.created_by,
                            updated_at=excluded.updated_at,
                            updated_by=excluded.updated_by,
                            deleted_at=excluded.deleted_at,
                            seq=excluded.seq
                        """,
                        (
                            rid,
                            str(r.get("sectionId", "")),
                            str(r.get("visaType", "")),
                            str(r.get("diseaseType", "")),
                            str(r.get("direction", "")),
                            str(r.get("chainage", "")),
                            str(r.get("part", "")),
                            str(r.get("quantity", "")),
                            str(r.get("method", "")),
                            str(r.get("remark", "")),
                            int(r.get("createdAt") or (ex["created_at"] if ex else now_ms)),
                            created_by,
                            upd_at,
                            updated_by,
                            int(del_at) if del_at is not None else None,
                            seq,
                        ),
                    )
                    changed = True

            for pr in body.get("processRecords") or []:
                prid = str(pr.get("id", "")).strip()
                if not prid:
                    continue
                ex = c.execute("SELECT * FROM process_records WHERE id=?", (prid,)).fetchone()
                del_at = pr.get("deletedAt")
                upd_at = int(pr.get("updatedAt") or now_ms)
                if del_at is not None and ex is not None and not _can_delete(ex["created_by"], user):
                    rejected.append({"type": "processRecord", "id": prid, "reason": "仅管理员或创建人可删除工序记录"})
                    continue
                if ex is None or upd_at > ex["updated_at"]:
                    created_by = (ex["created_by"] if ex and ex["created_by"] else str(pr.get("createdBy") or user["name"]))
                    updated_by = str(pr.get("updatedBy") or user["name"])
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO process_records (id, project_id, process_name, direction, start_chainage,
                                                     end_chainage, part, work_date, remark, created_at, created_by,
                                                     updated_at, updated_by, deleted_at, seq)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET
                            project_id=excluded.project_id,
                            process_name=excluded.process_name,
                            direction=excluded.direction,
                            start_chainage=excluded.start_chainage,
                            end_chainage=excluded.end_chainage,
                            part=excluded.part,
                            work_date=excluded.work_date,
                            remark=excluded.remark,
                            created_by=excluded.created_by,
                            updated_at=excluded.updated_at,
                            updated_by=excluded.updated_by,
                            deleted_at=excluded.deleted_at,
                            seq=excluded.seq
                        """,
                        (
                            prid,
                            str(pr.get("projectId", "")),
                            str(pr.get("processName", "")),
                            str(pr.get("direction", "")),
                            str(pr.get("startChainage", "")),
                            str(pr.get("endChainage", "")),
                            str(pr.get("part", "")),
                            str(pr.get("workDate", "")),
                            str(pr.get("remark", "")),
                            int(pr.get("createdAt") or (ex["created_at"] if ex else now_ms)),
                            created_by,
                            upd_at,
                            updated_by,
                            int(del_at) if del_at is not None else None,
                            seq,
                        ),
                    )
                    changed = True

            for ph in body.get("photos") or []:
                phid = str(ph.get("id", "")).strip()
                if not phid:
                    continue
                ex = c.execute("SELECT * FROM photos WHERE id=?", (phid,)).fetchone()
                del_at = ph.get("deletedAt")
                upd_at = int(ph.get("updatedAt") or now_ms)
                if del_at is not None and ex is not None and not _can_delete(ex["uploaded_by"], user):
                    rejected.append({"type": "photo", "id": phid, "reason": "仅管理员或上传人可删除照片"})
                    continue
                if ex is None or upd_at >= ex["updated_at"]:
                    up_by = (ex["uploaded_by"] if ex and ex["uploaded_by"] else str(ph.get("uploadedBy") or user["name"]))
                    has_file = ex["has_file"] if ex else (1 if os.path.exists(os.path.join(PHOTO_DIR, f"{phid}.jpg")) else 0)
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO photos (id, record_id, type, file_name, taken_at, uploaded_by,
                                            has_file, updated_at, deleted_at, seq)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET
                            record_id=excluded.record_id,
                            type=excluded.type,
                            file_name=excluded.file_name,
                            uploaded_by=excluded.uploaded_by,
                            has_file=MAX(photos.has_file, excluded.has_file),
                            updated_at=excluded.updated_at,
                            deleted_at=excluded.deleted_at,
                            seq=excluded.seq
                        """,
                        (
                            phid,
                            str(ph.get("recordId", "")),
                            str(ph.get("type", "")),
                            str(ph.get("fileName", f"{phid}.jpg")),
                            int(ph.get("takenAt") or (ex["taken_at"] if ex else now_ms)),
                            up_by,
                            has_file,
                            upd_at,
                            int(del_at) if del_at is not None else None,
                            seq,
                        ),
                    )
                    changed = True

            for cfg in body.get("configs") or []:
                ckey = str(cfg.get("key", "")).strip()
                if not ckey or "value" not in cfg:
                    continue
                ex = c.execute("SELECT * FROM shared_config WHERE key=?", (ckey,)).fetchone()
                upd_at = int(cfg.get("updatedAt") or now_ms)
                if ex is None or upd_at >= ex["updated_at"]:
                    seq = _next_seq(c)
                    c.execute(
                        """
                        INSERT INTO shared_config (key, value_json, updated_at, updated_by, seq)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT(key) DO UPDATE SET
                            value_json=excluded.value_json,
                            updated_at=excluded.updated_at,
                            updated_by=excluded.updated_by,
                            seq=excluded.seq
                        """,
                        (
                            ckey,
                            json.dumps(cfg["value"], ensure_ascii=False),
                            upd_at,
                            user["name"],
                            seq,
                        ),
                    )
                    changed = True

            c.commit()
            latest = _current_seq(c)
        finally:
            c.close()

    if changed:
        hub.notify(latest, user["name"])
    return {"latestSeq": latest, "rejected": rejected}


def _process_and_save_photo(photo_id: str, raw_bytes: bytes):
    img = Image.open(io.BytesIO(raw_bytes))
    img = ImageOps.exif_transpose(img)
    if img.mode != "RGB":
        img = img.convert("RGB")
    w, h = img.size
    if max(w, h) > 2048:
        scale = 2048.0 / max(w, h)
        img = img.resize((max(1, int(round(w * scale))), max(1, int(round(h * scale)))), Image.Resampling.LANCZOS)

    full_path = os.path.join(PHOTO_DIR, f"{photo_id}.jpg")
    tmp_full = full_path + ".tmp"
    img.save(tmp_full, format="JPEG", quality=88, optimize=True)
    os.replace(tmp_full, full_path)

    thumb = img.copy()
    tw, th = thumb.size
    if max(tw, th) > 360:
        tscale = 360.0 / max(tw, th)
        thumb = thumb.resize((max(1, int(round(tw * tscale))), max(1, int(round(th * tscale)))), Image.Resampling.LANCZOS)
    thumb_path = os.path.join(THUMB_DIR, f"{photo_id}.jpg")
    tmp_thumb = thumb_path + ".tmp"
    thumb.save(tmp_thumb, format="JPEG", quality=80, optimize=True)
    os.replace(tmp_thumb, thumb_path)


@app.post("/api/photos/{photo_id}")
async def upload_photo(
    photo_id: str,
    file: UploadFile = File(...),
    user: dict[str, Any] = Depends(current_user),
):
    safe_id = os.path.basename(photo_id)
    if safe_id != photo_id or not safe_id:
        raise HTTPException(status_code=400, detail="无效的照片 ID")
    raw_bytes = await file.read()
    if not raw_bytes:
        raise HTTPException(status_code=400, detail="空文件")

    try:
        await asyncio.to_thread(_process_and_save_photo, safe_id, raw_bytes)
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"图片解析失败：{e}")

    now_ms = int(time.time() * 1000)
    with _db_lock:
        c = _conn()
        try:
            ex = c.execute("SELECT * FROM photos WHERE id=?", (safe_id,)).fetchone()
            seq = _next_seq(c)
            if ex is not None:
                c.execute(
                    "UPDATE photos SET has_file=1, updated_at=?, seq=? WHERE id=?",
                    (max(now_ms, ex["updated_at"]), seq, safe_id),
                )
            c.commit()
            latest = _current_seq(c)
        finally:
            c.close()

    hub.notify(latest, user["name"])
    return {"ok": True, "id": safe_id, "latestSeq": latest}


@app.get("/api/photos/{photo_id}")
def get_photo(
    photo_id: str,
    thumb: int = Query(default=0),
    user: dict[str, Any] = Depends(current_user),
):
    safe_id = os.path.basename(photo_id)
    if safe_id != photo_id:
        raise HTTPException(status_code=400, detail="无效的照片 ID")
    full_path = os.path.join(PHOTO_DIR, f"{safe_id}.jpg")
    thumb_path = os.path.join(THUMB_DIR, f"{safe_id}.jpg")
    target = thumb_path if (thumb and os.path.exists(thumb_path)) else full_path
    if not os.path.exists(target):
        raise HTTPException(status_code=404, detail="照片文件不存在")
    return FileResponse(target, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=86400"})


@app.post("/api/export/docx")
async def export_docx(request: Request, user: dict[str, Any] = Depends(current_user)):
    body = await request.json()
    section_id = str(body.get("sectionId", "")).strip()
    visa_type = str(body.get("visaType", "")).strip()
    diseases_req = body.get("diseases")

    c = _conn()
    try:
        sec_row = c.execute("SELECT * FROM sections WHERE id=? AND deleted_at IS NULL", (section_id,)).fetchone()
        if not sec_row:
            raise HTTPException(status_code=404, detail="段落不存在")
        proj_row = c.execute("SELECT * FROM projects WHERE id=? AND deleted_at IS NULL", (sec_row["project_id"],)).fetchone()
        if not proj_row:
            raise HTTPException(status_code=404, detail="项目不存在")

        cfg_row = c.execute("SELECT value_json FROM shared_config WHERE key='dicts'").fetchone()
        dicts = json.loads(cfg_row["value_json"]) if cfg_row else {}
        known_photo_types = dicts.get("photoTypes") or ["处置前", "处置", "举牌确认", "其他"]
        disease_specs = dicts.get("diseaseSpecs") or {}
        dict_diseases = (dicts.get("diseasesByVisaType") or {}).get(visa_type) or []

        rec_rows = c.execute(
            "SELECT * FROM records WHERE section_id=? AND visa_type=? AND deleted_at IS NULL",
            (section_id, visa_type),
        ).fetchall()
        ph_by_rec: dict[str, list[dict[str, Any]]] = {}
        if rec_rows:
            rec_ids = [r["id"] for r in rec_rows]
            qmarks = ",".join("?" for _ in rec_ids)
            for pr in c.execute(f"SELECT * FROM photos WHERE record_id IN ({qmarks}) AND deleted_at IS NULL ORDER BY taken_at", rec_ids):
                ph_by_rec.setdefault(pr["record_id"], []).append(_row_to_photo(pr))
    finally:
        c.close()

    all_recs = []
    for r in rec_rows:
        rd = _row_to_record(r)
        rd["photos"] = ph_by_rec.get(rd["id"], [])
        if parse_chainage(rd["chainage"]) is not None or rd["photos"]:
            all_recs.append(rd)

    if not all_recs:
        raise HTTPException(status_code=400, detail="该段落下没有可导出的有效记录")

    def sort_rec(rec: dict[str, Any]):
        d_idx = 0 if rec["direction"] == "上行" else (1 if rec["direction"] == "下行" else 2)
        ch = parse_chainage(rec["chainage"])
        ch_key = float(ch) if ch is not None else float("inf")
        return (d_idx, ch_key, rec["createdAt"])

    if isinstance(diseases_req, list) and diseases_req:
        order_list = [str(x) for x in diseases_req]
    else:
        present = list(dict.fromkeys(r["diseaseType"] for r in all_recs))
        order_list = list(dict.fromkeys([d for d in dict_diseases if d in present] + present))

    groups: list[tuple[str, list[dict[str, Any]]]] = []
    for d in order_list:
        sub = sorted([r for r in all_recs if r["diseaseType"] == d], key=sort_rec)
        if sub:
            groups.append((d, sub))

    if not groups:
        raise HTTPException(status_code=400, detail="所选类型下没有可导出的记录")

    doc_bytes = await asyncio.to_thread(
        build_docx,
        _row_to_project(proj_row),
        _row_to_section(sec_row),
        visa_type,
        groups,
        PHOTO_DIR,
        known_photo_types,
        disease_specs,
    )

    s_dir = (sec_row["direction"] or "").strip()
    s_km = (sec_row["start_km"] or "").strip()
    e_km = (sec_row["end_km"] or "").strip()
    km_part = f"K{s_km}~K{e_km}" if (s_km and e_km) else (f"K{s_km}" if s_km else (f"K{e_km}" if e_km else ""))
    sec_name = f"{s_dir}{km_part}" or (sec_row["remark"] or "").strip() or "未命名段落"
    suffix = groups[0][0] if len(groups) == 1 else "病害汇总"
    stamp = time.strftime("%Y%m%d_%H%M")
    fname = f"{sec_name}_{suffix}_现场签证_{stamp}.docx"
    encoded_name = urllib.parse.quote(fname)
    return Response(
        content=doc_bytes,
        media_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded_name}"},
    )


@app.post("/api/export/process_docx")
async def export_process_docx(request: Request, user: dict[str, Any] = Depends(current_user)):
    body = await request.json()
    project_id = str(body.get("projectId", "")).strip()
    procs_req = body.get("processes")
    hide_empty = bool(body.get("hideEmptyPhotoCols", False))

    c = _conn()
    try:
        proj_row = c.execute("SELECT * FROM projects WHERE id=? AND deleted_at IS NULL", (project_id,)).fetchone()
        if not proj_row:
            raise HTTPException(status_code=404, detail="项目不存在")

        cfg_row = c.execute("SELECT value_json FROM shared_config WHERE key='dicts'").fetchone()
        dicts = json.loads(cfg_row["value_json"]) if cfg_row else {}
        known_photo_types = dicts.get("processPhotoTypes") or ["施工前", "施工中", "施工后", "检测", "举牌"]
        dict_processes = dicts.get("processes") or []

        rec_rows = c.execute(
            "SELECT * FROM process_records WHERE project_id=? AND deleted_at IS NULL",
            (project_id,),
        ).fetchall()
        ph_by_rec: dict[str, list[dict[str, Any]]] = {}
        if rec_rows:
            rec_ids = [r["id"] for r in rec_rows]
            qmarks = ",".join("?" for _ in rec_ids)
            for pr in c.execute(f"SELECT * FROM photos WHERE record_id IN ({qmarks}) AND deleted_at IS NULL ORDER BY taken_at", rec_ids):
                ph_by_rec.setdefault(pr["record_id"], []).append(_row_to_photo(pr))
    finally:
        c.close()

    all_recs = []
    for r in rec_rows:
        rd = _row_to_process_record(r)
        rd["photos"] = ph_by_rec.get(rd["id"], [])
        if rd["startChainage"].strip() or rd["endChainage"].strip() or rd["photos"]:
            all_recs.append(rd)

    if not all_recs:
        raise HTTPException(status_code=400, detail="该项目下没有可导出的工序记录")

    def sort_rec(rec: dict[str, Any]):
        d_idx = 0 if rec["direction"] == "上行" else (1 if rec["direction"] == "下行" else 2)
        ch = parse_chainage(rec["startChainage"]) or parse_chainage(rec["endChainage"])
        ch_key = float(ch) if ch is not None else float("inf")
        return (d_idx, ch_key, rec["createdAt"])

    if isinstance(procs_req, list) and procs_req:
        order_list = [str(x) for x in procs_req]
    else:
        present = list(dict.fromkeys(r["processName"] for r in all_recs))
        order_list = list(dict.fromkeys([p for p in dict_processes if p in present] + present))

    groups: list[tuple[str, list[dict[str, Any]]]] = []
    for p in order_list:
        sub = sorted([r for r in all_recs if r["processName"] == p], key=sort_rec)
        if sub:
            groups.append((p, sub))

    if not groups:
        raise HTTPException(status_code=400, detail="所选工序下没有可导出的记录")

    doc_bytes = await asyncio.to_thread(
        build_process_docx,
        _row_to_project(proj_row),
        groups,
        PHOTO_DIR,
        known_photo_types,
        hide_empty,
    )

    suffix = groups[0][0] if len(groups) == 1 else "工序汇总"
    stamp = time.strftime("%Y%m%d_%H%M")
    fname = f"{proj_row['name']}_{suffix}_工序照片_{stamp}.docx"
    encoded_name = urllib.parse.quote(fname)
    return Response(
        content=doc_bytes,
        media_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded_name}"},
    )


@app.websocket("/api/ws")
async def websocket_endpoint(ws: WebSocket, token: str = Query(default="")):
    try:
        verify_token(token)
    except HTTPException:
        await ws.close(code=4001)
        return
    await hub.connect(ws)
    try:
        while True:
            msg = await ws.receive_text()
            if msg == "ping":
                await ws.send_text("pong")
    except WebSocketDisconnect:
        hub.disconnect(ws)
    except Exception:
        hub.disconnect(ws)


@app.get("/favicon.png")
@app.get("/favicon.ico")
def favicon():
    fp = os.path.join(STATIC_DIR, "favicon.png")
    if not os.path.exists(fp):
        raise HTTPException(status_code=404, detail="favicon not found")
    return FileResponse(fp, media_type="image/png", headers={"Cache-Control": "public, max-age=86400"})


@app.get("/apple-touch-icon.png")
def apple_touch_icon():
    fp = os.path.join(STATIC_DIR, "apple-touch-icon.png")
    if not os.path.exists(fp):
        raise HTTPException(status_code=404, detail="apple-touch-icon not found")
    return FileResponse(fp, media_type="image/png", headers={"Cache-Control": "public, max-age=86400"})


@app.get("/manifest.json")
def manifest_json():
    fp = os.path.join(STATIC_DIR, "manifest.json")
    if not os.path.exists(fp):
        raise HTTPException(status_code=404, detail="manifest not found")
    return FileResponse(fp, media_type="application/manifest+json; charset=utf-8", headers={"Cache-Control": "no-cache"})


@app.get("/sw.js")
def service_worker():
    fp = os.path.join(STATIC_DIR, "sw.js")
    if not os.path.exists(fp):
        raise HTTPException(status_code=404, detail="sw not found")
    return FileResponse(fp, media_type="application/javascript; charset=utf-8", headers={"Cache-Control": "no-cache", "Service-Worker-Allowed": "/"})


@app.get("/")
def web_index():
    index_path = os.path.join(STATIC_DIR, "index.html")
    if not os.path.exists(index_path):
        return HTMLResponse("<h1>SiteVisa Web UI not found</h1>", status_code=404)
    return FileResponse(index_path, media_type="text/html; charset=utf-8")
