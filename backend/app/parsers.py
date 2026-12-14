"""
Parsing des SMS Mobile Money par operateur.

Le parsing est fait cote SERVEUR : le telephone envoie juste le SMS brut
+ l'expediteur. Si un operateur change le format du message, on met a jour
ce fichier sans republier l'APK.

Chaque parser renvoie un dict normalise, ou None si le SMS ne correspond pas.
"""

import re
from datetime import datetime
from typing import Optional


def _to_int(raw: str) -> int:
    """'3 150' ou '4 507 929' -> 3150 / 4507929 (enleve espaces et insecables)."""
    return int(re.sub(r"[\s ]", "", raw))


# ---------------------------------------------------------------------------
# TELMA - MVola
# Exemples :
#   "3 150 Ar recu de ANDONIRINA 0345073991 le 13/12/26 a 17:20. Raison: transfer. Solde: 4 507 929 Ar. Ref 12597160970"
#   "4 150 Ar recu de Louis Jacquot 0385887244 le 13/12/26 a 17:27. Raison: 100. Solde: 4 512 079 Ar. Ref 12597480761"
# ---------------------------------------------------------------------------
MVOLA_RE = re.compile(
    r"([\d\s ]+?)\s*Ar\s+recu\s+de\s+(.+?)\s+(03\d{8})\s+le\s+"
    r"(\d{2}/\d{2}/\d{2})\s+a\s+(\d{2}:\d{2})\.?\s*"
    r"Raison\s*:\s*(.+?)\.\s*"
    r"Solde\s*:\s*([\d\s ]+?)\s*Ar\.?\s*"
    r"Ref\s+(\d+)",
    re.IGNORECASE,
)


def parse_mvola(body: str) -> Optional[dict]:
    m = MVOLA_RE.search(body)
    if not m:
        return None
    amount, name, msisdn, date_s, time_s, reason, balance, ref = m.groups()

    tx_time = None
    try:
        tx_time = datetime.strptime(f"{date_s} {time_s}", "%d/%m/%y %H:%M")
    except ValueError:
        pass

    return {
        "operator": "TELMA_MVOLA",
        "amount": _to_int(amount),
        "sender_name": name.strip(),
        "sender_msisdn": msisdn,
        "reason": reason.strip(),
        "balance": _to_int(balance),
        "reference": ref,
        "tx_time": tx_time,
    }


# ---------------------------------------------------------------------------
# AIRTEL - AirtelMoney (texte en malgache, pas de nom, date dans la Ref)
# Exemple :
#   "Naharay Ar 8000 avy @ 0377924895.Toe bolanao Ar 48635. Antsoy ny 4361*1# raha hampiditra fahana. REFCI261213.1741.E94417"
#   REFCI 261213 .1741 -> 2026-12-13 17:41
# ---------------------------------------------------------------------------
AIRTEL_RE = re.compile(
    r"Naharay\s+Ar\s+([\d\s ]+?)\s+avy\s+@\s*(0\d{9})\.?\s*"
    r"Toe\s+bolanao\s+Ar\s+([\d\s ]+?)\.?\s"
    r".*?(REFCI(\d{6})\.(\d{4})\.[A-Z0-9]+)",
    re.IGNORECASE,
)


def parse_airtel(body: str) -> Optional[dict]:
    m = AIRTEL_RE.search(body)
    if not m:
        return None
    amount, msisdn, balance, ref, date6, time4 = m.groups()

    tx_time = None
    try:
        # date6 = YYMMDD, time4 = HHMM
        tx_time = datetime.strptime(f"{date6} {time4}", "%y%m%d %H%M")
    except ValueError:
        pass

    return {
        "operator": "AIRTEL",
        "amount": _to_int(amount),
        "sender_name": None,
        "sender_msisdn": msisdn,
        "reason": None,
        "balance": _to_int(balance),
        "reference": ref,
        "tx_time": tx_time,
    }


# ---------------------------------------------------------------------------
# ORANGE - Orange Money (pas de nom, date encodee dans le Trans Id)
# Exemple (les retours a la ligne au milieu sont possibles) :
#   "Vous avez recu un transfert de 173000Ar venant du 0373568857 Nouveau Solde:
#    180239Ar. Trans Id:
#    PP261210.1443.C96031. Orange Money vous remercie. ..."
#   PP 261210 .1443 -> 2026-12-10 14:43
# ---------------------------------------------------------------------------
ORANGE_RE = re.compile(
    r"Vous\s+avez\s+recu\s+un\s+transfert\s+de\s*([\d\s ]+?)\s*Ar\s+"
    r"venant\s+du\s+(0\d{9})"
    r".*?Nouveau\s+Solde\s*:\s*([\d\s ]+?)\s*Ar"
    r".*?Trans\s*Id\s*:\s*([A-Z]{2}(\d{6})\.(\d{4})\.[A-Z0-9]+)",
    re.IGNORECASE | re.DOTALL,  # DOTALL : tolere les retours a la ligne
)


def parse_orange(body: str) -> Optional[dict]:
    m = ORANGE_RE.search(body)
    if not m:
        return None
    amount, msisdn, balance, ref, date6, time4 = m.groups()

    tx_time = None
    try:
        # date6 = YYMMDD, time4 = HHMM (encodes dans le Trans Id)
        tx_time = datetime.strptime(f"{date6} {time4}", "%y%m%d %H%M")
    except ValueError:
        pass

    return {
        "operator": "ORANGE",
        "amount": _to_int(amount),
        "sender_name": None,
        "sender_msisdn": msisdn,
        "reason": None,
        "balance": _to_int(balance),
        "reference": ref,
        "tx_time": tx_time,
    }


# Routage par expediteur du SMS (sender). On accepte quelques variantes de nom.
SENDER_ROUTES = {
    "MVOLA": parse_mvola,
    "AIRTELMONEY": parse_airtel,
    "AIRTEL MONEY": parse_airtel,
    "AIRTEL": parse_airtel,
    "ORANGE MONEY": parse_orange,
    "ORANGEMONEY": parse_orange,
    "ORANGE": parse_orange,
}


def parse_sms(sender: str, body: str) -> Optional[dict]:
    """Choisit le parser selon l'expediteur, avec repli sur tous les parsers."""
    key = (sender or "").strip().upper()
    parser = SENDER_ROUTES.get(key)
    if parser:
        result = parser(body)
        if result:
            return result
    # Repli : certains telephones remplacent le nom par un numero court.
    for fn in (parse_mvola, parse_airtel, parse_orange):
        result = fn(body)
        if result:
            return result
    return None
