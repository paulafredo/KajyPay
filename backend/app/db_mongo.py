"""
Implementation MongoDB (par defaut).

Variables d'environnement :
  MONGODB_URI  = mongodb+srv://user:pass@cluster.xxx.mongodb.net/?retryWrites=true&w=majority
  MONGODB_DB   = nom de la base (def: payments)

Fonctionne avec MongoDB Atlas (gratuit) et Vercel.
Anti-doublon : index unique (operator, reference).
"""

import os
from datetime import datetime, timezone

_client = None  # reutilise entre invocations "chaudes" (serverless)
_indexed = False


def _col():
    global _client, _indexed
    from pymongo import MongoClient, ASCENDING, DESCENDING
    uri = os.environ.get("MONGODB_URI", "")
    if not uri:
        raise RuntimeError("MONGODB_URI non configuree")
    if _client is None:
        _client = MongoClient(uri, serverSelectionTimeoutMS=10000)
    db = _client[os.environ.get("MONGODB_DB", "payments")]
    col = db["transactions"]
    if not _indexed:
        # idempotent : cree les index au premier appel
        col.create_index([("operator", ASCENDING), ("reference", ASCENDING)], unique=True)
        col.create_index([("operator", ASCENDING), ("amount", ASCENDING), ("status", ASCENDING)])
        col.create_index([("sender_msisdn", ASCENDING)])
        _indexed = True
    return col


def _clean(doc):
    """Retire _id (ObjectId non serialisable) pour les reponses JSON."""
    if doc is None:
        return None
    doc.pop("_id", None)
    return doc


def insert_transaction(tx: dict, raw_body: str, device_id):
    from pymongo.errors import DuplicateKeyError
    col = _col()
    doc = {
        **tx,
        "raw_body": raw_body,
        "device_id": device_id,
        "status": "UNUSED",
        "order_id": None,
        "created_at": datetime.now(timezone.utc),
    }
    try:
        col.insert_one(doc)
        return _clean(dict(doc)), True
    except DuplicateKeyError:
        existing = col.find_one(
            {"operator": tx["operator"], "reference": tx["reference"]}
        )
        return _clean(existing), False


def find_transaction(operator, amount, reference, msisdn):
    from pymongo import DESCENDING
    query = {}
    if operator:
        query["operator"] = operator
    if amount is not None:
        query["amount"] = amount
    if reference:
        query["reference"] = reference
    if msisdn:
        query["sender_msisdn"] = msisdn
    if not query:
        return None
    col = _col()
    doc = col.find_one(query, sort=[("created_at", DESCENDING)])
    return _clean(doc)


def list_transactions(operator=None, status=None, limit=50, skip=0,
                      q=None, date_from=None, date_to=None):
    import re as _re
    from pymongo import DESCENDING
    query = {}
    if operator:
        query["operator"] = operator
    if status:
        query["status"] = status
    if q:
        rx = {"$regex": _re.escape(q), "$options": "i"}
        query["$or"] = [
            {"reference": rx}, {"sender_msisdn": rx}, {"sender_name": rx},
        ]
    if date_from or date_to:
        rng = {}
        if date_from:
            rng["$gte"] = date_from
        if date_to:
            rng["$lte"] = date_to
        query["created_at"] = rng
    col = _col()
    total = col.count_documents(query)
    cursor = (col.find(query)
                 .sort([("created_at", DESCENDING)])
                 .skip(int(skip))
                 .limit(int(limit)))
    items = [_clean(d) for d in cursor]
    return items, total


def stats_daily(since_dt, tz_offset="+03:00"):
    """Totaux par jour (heure de Madagascar) depuis since_dt.
    Renvoie [{'date': 'YYYY-MM-DD', 'count': n, 'amount': a}, ...]."""
    col = _col()
    pipeline = [
        {"$match": {"created_at": {"$gte": since_dt}}},
        {"$group": {
            "_id": {"$dateToString": {
                "format": "%Y-%m-%d", "date": "$created_at", "timezone": tz_offset}},
            "count": {"$sum": 1},
            "amount": {"$sum": "$amount"},
        }},
        {"$sort": {"_id": 1}},
    ]
    return [
        {"date": r["_id"], "count": r["count"], "amount": r["amount"]}
        for r in col.aggregate(pipeline)
    ]


def stats_since(since_dt):
    """(count, somme des montants) depuis since_dt (None = depuis toujours)."""
    col = _col()
    match = {"created_at": {"$gte": since_dt}} if since_dt else {}
    pipeline = [
        {"$match": match},
        {"$group": {"_id": None, "n": {"$sum": 1}, "total": {"$sum": "$amount"}}},
    ]
    res = list(col.aggregate(pipeline))
    if not res:
        return 0, 0
    return res[0]["n"], res[0]["total"]


def consume_transaction(operator, reference, order_id):
    from pymongo import ReturnDocument
    col = _col()
    # atomique : ne passe a USED que si encore UNUSED -> empeche le double usage
    doc = col.find_one_and_update(
        {"operator": operator, "reference": reference, "status": "UNUSED"},
        {"$set": {"status": "USED", "order_id": order_id}},
        return_document=ReturnDocument.AFTER,
    )
    return _clean(doc)
