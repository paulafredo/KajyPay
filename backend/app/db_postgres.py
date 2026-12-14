"""
Implementation Postgres (optionnelle).
Active avec DB_BACKEND=postgres et DATABASE_URL (URL poolee en serverless).
"""

import os

DATABASE_URL = os.environ.get("DATABASE_URL", "")


def _conn():
    import psycopg
    from psycopg.rows import dict_row
    if not DATABASE_URL:
        raise RuntimeError("DATABASE_URL non configuree")
    return psycopg.connect(DATABASE_URL, row_factory=dict_row, autocommit=True)


def insert_transaction(tx: dict, raw_body: str, device_id):
    sql = """
        INSERT INTO transactions
            (operator, amount, sender_name, sender_msisdn, reason,
             balance, reference, tx_time, raw_body, device_id)
        VALUES
            (%(operator)s, %(amount)s, %(sender_name)s, %(sender_msisdn)s, %(reason)s,
             %(balance)s, %(reference)s, %(tx_time)s, %(raw_body)s, %(device_id)s)
        ON CONFLICT (operator, reference) DO NOTHING
        RETURNING *;
    """
    params = {**tx, "raw_body": raw_body, "device_id": device_id}
    with _conn() as conn, conn.cursor() as cur:
        cur.execute(sql, params)
        row = cur.fetchone()
        if row:
            return row, True
        cur.execute(
            "SELECT * FROM transactions WHERE operator=%s AND reference=%s",
            (tx["operator"], tx["reference"]),
        )
        return cur.fetchone(), False


def find_transaction(operator, amount, reference, msisdn):
    clauses, params = [], []
    if operator:
        clauses.append("operator = %s"); params.append(operator)
    if amount is not None:
        clauses.append("amount = %s"); params.append(amount)
    if reference:
        clauses.append("reference = %s"); params.append(reference)
    if msisdn:
        clauses.append("sender_msisdn = %s"); params.append(msisdn)
    if not clauses:
        return None
    sql = ("SELECT * FROM transactions WHERE " + " AND ".join(clauses)
           + " ORDER BY created_at DESC LIMIT 1")
    with _conn() as conn, conn.cursor() as cur:
        cur.execute(sql, params)
        return cur.fetchone()


def list_transactions(operator=None, status=None, limit=50, skip=0,
                      q=None, date_from=None, date_to=None):
    clauses, params = [], []
    if operator:
        clauses.append("operator = %s"); params.append(operator)
    if status:
        clauses.append("status = %s"); params.append(status)
    if q:
        like = f"%{q}%"
        clauses.append("(reference ILIKE %s OR sender_msisdn ILIKE %s OR sender_name ILIKE %s)")
        params.extend([like, like, like])
    if date_from:
        clauses.append("created_at >= %s"); params.append(date_from)
    if date_to:
        clauses.append("created_at <= %s"); params.append(date_to)
    where = (" WHERE " + " AND ".join(clauses)) if clauses else ""
    with _conn() as conn, conn.cursor() as cur:
        cur.execute(f"SELECT count(*) AS n FROM transactions{where}", params)
        total = cur.fetchone()["n"]
        cur.execute(
            f"SELECT * FROM transactions{where} ORDER BY created_at DESC "
            f"LIMIT %s OFFSET %s",
            params + [int(limit), int(skip)],
        )
        return cur.fetchall(), total


def stats_daily(since_dt, tz_offset="+03:00"):
    """Totaux par jour (heure de Madagascar) depuis since_dt."""
    with _conn() as conn, conn.cursor() as cur:
        cur.execute(
            "SELECT to_char((created_at + interval '3 hours')::date, 'YYYY-MM-DD') AS d, "
            "count(*) AS n, coalesce(sum(amount),0) AS total "
            "FROM transactions WHERE created_at >= %s "
            "GROUP BY d ORDER BY d", (since_dt,))
        return [
            {"date": r["d"], "count": r["n"], "amount": int(r["total"])}
            for r in cur.fetchall()
        ]


def stats_since(since_dt):
    """(count, somme des montants) depuis since_dt (None = depuis toujours)."""
    with _conn() as conn, conn.cursor() as cur:
        if since_dt:
            cur.execute(
                "SELECT count(*) AS n, coalesce(sum(amount),0) AS total "
                "FROM transactions WHERE created_at >= %s", (since_dt,))
        else:
            cur.execute(
                "SELECT count(*) AS n, coalesce(sum(amount),0) AS total FROM transactions")
        row = cur.fetchone()
        return row["n"], int(row["total"])


def consume_transaction(operator, reference, order_id):
    sql = """
        UPDATE transactions
           SET status = 'USED', order_id = %s
         WHERE operator = %s AND reference = %s AND status = 'UNUSED'
        RETURNING *;
    """
    with _conn() as conn, conn.cursor() as cur:
        cur.execute(sql, (order_id, operator, reference))
        return cur.fetchone()
