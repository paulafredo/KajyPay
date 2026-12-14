"""
Selecteur de base de donnees.

Choisis le moteur avec la variable d'environnement DB_BACKEND :
    DB_BACKEND=mongodb   (defaut)  -> app/db_mongo.py      (MONGODB_URI, MONGODB_DB)
    DB_BACKEND=postgres            -> app/db_postgres.py   (DATABASE_URL)

Toutes les implementations exposent la meme interface :
    insert_transaction(tx, raw_body, device_id) -> (row: dict, created: bool)
    find_transaction(operator, amount, reference, msisdn) -> dict | None
    consume_transaction(operator, reference, order_id) -> dict | None

Pour ajouter une autre base (MySQL, Firestore...), cree app/db_xxx.py
avec ces 3 fonctions et ajoute-le dans _BACKENDS.
"""

import os

_BACKEND_NAME = os.environ.get("DB_BACKEND", "mongodb").strip().lower()


def _impl():
    if _BACKEND_NAME in ("mongo", "mongodb"):
        from app import db_mongo
        return db_mongo
    if _BACKEND_NAME in ("postgres", "postgresql", "pg"):
        from app import db_postgres
        return db_postgres
    raise RuntimeError(f"DB_BACKEND inconnu: {_BACKEND_NAME}")


def insert_transaction(tx, raw_body, device_id):
    return _impl().insert_transaction(tx, raw_body, device_id)


def find_transaction(operator=None, amount=None, reference=None, msisdn=None):
    return _impl().find_transaction(operator, amount, reference, msisdn)


def consume_transaction(operator, reference, order_id):
    return _impl().consume_transaction(operator, reference, order_id)


def list_transactions(operator=None, status=None, limit=50, skip=0,
                      q=None, date_from=None, date_to=None):
    return _impl().list_transactions(operator, status, limit, skip,
                                     q, date_from, date_to)


def stats_since(since_dt=None):
    return _impl().stats_since(since_dt)


def stats_daily(since_dt):
    return _impl().stats_daily(since_dt)
