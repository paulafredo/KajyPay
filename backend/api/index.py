"""
Kajy Pay API - verification automatique des paiements Mobile Money (Madagascar).
Point d'entree Vercel (api/index.py).

Routes :
  GET  /                     -> ping
  POST /webhook/sms          -> appele par le TELEPHONE (app Kajy Pay). Parse + stocke.
  GET  /verify               -> appele par TON SITE. Verifie un paiement.
  GET  /transactions         -> liste paginee (tableau de bord / app).
  GET  /stats                -> totaux du jour + globaux (dashboard app).
  POST /transactions/consume -> marque un paiement utilise (anti-rejeu commande).

Securite :
  - Toutes les routes exigent  Authorization: Bearer <API_KEY>.
  - /webhook/sms exige EN PLUS une signature anti-falsification/anti-rejeu :
        X-Timestamp : epoch millisecondes au moment de l'envoi
        X-Signature : hex( HMAC-SHA256( key=API_KEY, msg="<timestamp>.<corps JSON brut>" ) )
    La requete est rejetee si la signature est fausse ou si l'horodatage
    s'ecarte de plus de WEBHOOK_MAX_SKEW_MIN minutes (def: 10).
"""

import hashlib
import hmac
import json
import os
import sys
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path

# Permet d'importer le paquet app/ quand Vercel execute api/index.py
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from fastapi import FastAPI, Header, HTTPException, Query, Request
from pydantic import BaseModel
from typing import Optional

from app import db
from app.parsers import parse_sms

API_KEY = os.environ.get("API_KEY", "")
MAX_SKEW_MIN = int(os.environ.get("WEBHOOK_MAX_SKEW_MIN", "10"))
# Fuseau de Madagascar pour le calcul "aujourd'hui"
TZ_MG = timezone(timedelta(hours=3))

app = FastAPI(title="Kajy Pay API", version="2.0")


class _StripVercelPrefix:
    """Filet de securite : si Vercel transmet le chemin reecrit (/api/index/...)
    au lieu du chemin original, on retire le prefixe pour retrouver nos routes.
    Applique tout en bas du fichier, apres l'enregistrement des routes."""

    def __init__(self, inner):
        self.inner = inner

    async def __call__(self, scope, receive, send):
        if scope.get("type") == "http":
            path = scope.get("path", "")
            for prefix in ("/api/index", "/api"):
                if path == prefix or path.startswith(prefix + "/"):
                    new_path = path[len(prefix):] or "/"
                    scope = dict(scope)
                    scope["path"] = new_path
                    scope["raw_path"] = new_path.encode()
                    break
        await self.inner(scope, receive, send)


def fail(status: int, message: str):
    raise HTTPException(status, detail={"success": False, "message": message})


def check_auth(authorization: Optional[str]):
    if not API_KEY:
        fail(500, "API_KEY non configuree cote serveur")
    if not hmac.compare_digest(authorization or "", f"Bearer {API_KEY}"):
        fail(401, "Cle API invalide")


def check_signature(raw_body: bytes, x_timestamp: Optional[str], x_signature: Optional[str]):
    """Anti-falsification + anti-rejeu pour le webhook."""
    if not x_timestamp or not x_signature:
        fail(401, "Signature manquante")
    try:
        ts_ms = int(x_timestamp)
    except ValueError:
        fail(401, "Horodatage invalide")
    skew = abs(time.time() * 1000 - ts_ms)
    if skew > MAX_SKEW_MIN * 60 * 1000:
        fail(401, "Horodatage expire (rejeu ?)")
    expected = hmac.new(
        API_KEY.encode(), f"{x_timestamp}.".encode() + raw_body, hashlib.sha256
    ).hexdigest()
    if not hmac.compare_digest(expected, (x_signature or "").lower()):
        fail(401, "Signature invalide")


def serialize(row: dict) -> dict:
    """Rend une transaction serialisable en JSON (dates -> ISO, sans raw_body)."""
    if not row:
        return row
    out = {}
    for k, v in row.items():
        if k == "raw_body":
            continue
        out[k] = v.isoformat() if isinstance(v, datetime) else v
    return out


# ---------- Modeles ----------
class ConsumeIn(BaseModel):
    operator: str
    reference: str
    order_id: str


# ---------- Routes ----------
@app.get("/")
def root():
    return {"success": True, "service": "kajy-pay", "version": "2.0"}


@app.post("/webhook/sms")
async def webhook_sms(
    request: Request,
    authorization: Optional[str] = Header(default=None),
    x_timestamp: Optional[str] = Header(default=None),
    x_signature: Optional[str] = Header(default=None),
):
    check_auth(authorization)
    raw = await request.body()
    check_signature(raw, x_timestamp, x_signature)

    try:
        data = json.loads(raw)
    except ValueError:
        fail(400, "JSON invalide")
    sender = str(data.get("sender", ""))
    body = str(data.get("body", ""))
    device_id = data.get("device_id")

    parsed = parse_sms(sender, body)
    if not parsed:
        # 200 + success:true pour que l'app ne reessaie pas en boucle,
        # mais stored=false : ce n'etait pas un SMS de paiement reconnu.
        return {"success": True, "stored": False, "message": "format_non_reconnu"}

    row, created = db.insert_transaction(parsed, body, device_id)
    return {
        "success": True,
        "stored": True,
        "created": created,  # False = doublon deja connu (ok)
        "operator": row["operator"],
        "amount": row["amount"],
        "reference": row["reference"],
    }


@app.get("/verify")
def verify(
    authorization: Optional[str] = Header(default=None),
    operator: Optional[str] = Query(default=None),
    amount: Optional[int] = Query(default=None),
    reference: Optional[str] = Query(default=None),
    msisdn: Optional[str] = Query(default=None),
):
    check_auth(authorization)
    row = db.find_transaction(operator, amount, reference, msisdn)
    if not row:
        return {"success": True, "found": False}
    return {
        "success": True,
        "found": True,
        "status": row["status"],
        "transaction": serialize(row),
    }


def _parse_dt(value: Optional[str]):
    """'2026-12-01' ou '2026-12-01T10:00:00' -> datetime (ou None)."""
    if not value:
        return None
    try:
        return datetime.fromisoformat(value)
    except ValueError:
        fail(400, f"Date invalide: {value}")


@app.get("/transactions")
def transactions(
    authorization: Optional[str] = Header(default=None),
    operator: Optional[str] = Query(default=None),
    status: Optional[str] = Query(default=None),
    q: Optional[str] = Query(default=None, max_length=60),
    date_from: Optional[str] = Query(default=None, alias="from"),
    date_to: Optional[str] = Query(default=None, alias="to"),
    limit: int = Query(default=50, ge=1, le=200),
    skip: int = Query(default=0, ge=0),
):
    """Liste paginee des paiements. Filtres : operateur, statut, q (recherche
    reference/numero/nom), from/to (dates ISO sur created_at)."""
    check_auth(authorization)
    items, total = db.list_transactions(
        operator, status, limit, skip,
        q, _parse_dt(date_from), _parse_dt(date_to))
    return {
        "success": True,
        "total": total,
        "limit": limit,
        "skip": skip,
        "items": [serialize(it) for it in items],
    }


@app.get("/stats")
def stats(authorization: Optional[str] = Header(default=None)):
    """Totaux du jour (heure de Madagascar) + globaux."""
    check_auth(authorization)
    now_mg = datetime.now(TZ_MG)
    day_start = now_mg.replace(hour=0, minute=0, second=0, microsecond=0)
    day_start_utc = day_start.astimezone(timezone.utc).replace(tzinfo=None)
    today = db.stats_since(day_start_utc)
    alltime = db.stats_since(None)
    return {
        "success": True,
        "today": {"count": today[0], "amount": today[1]},
        "all_time": {"count": alltime[0], "amount": alltime[1]},
    }


@app.get("/stats/daily")
def stats_daily(
    authorization: Optional[str] = Header(default=None),
    days: int = Query(default=7, ge=1, le=90),
):
    """Totaux par jour (heure de Madagascar) sur les N derniers jours."""
    check_auth(authorization)
    now_mg = datetime.now(TZ_MG)
    start = (now_mg - timedelta(days=days - 1)).replace(
        hour=0, minute=0, second=0, microsecond=0)
    start_utc = start.astimezone(timezone.utc).replace(tzinfo=None)
    return {"success": True, "days": days, "items": db.stats_daily(start_utc)}


@app.post("/transactions/consume")
def consume(data: ConsumeIn, authorization: Optional[str] = Header(default=None)):
    check_auth(authorization)
    row = db.consume_transaction(data.operator, data.reference, data.order_id)
    if not row:
        # Soit introuvable, soit deja USED -> on refuse pour eviter le double usage
        fail(409, "Transaction introuvable ou deja utilisee")
    return {
        "success": True,
        "consumed": True,
        "order_id": row["order_id"],
        "reference": row["reference"],
    }


# Applique le filet de securite (voir _StripVercelPrefix plus haut).
# Vercel sert la variable `app`, qui enveloppe l'app FastAPI avec ses routes.
app = _StripVercelPrefix(app)
