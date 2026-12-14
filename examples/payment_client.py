"""
Client Python reutilisable pour verifier un paiement Mobile Money
aupres de ton API (backend FastAPI deploye sur Vercel).

Dependance : requests  ->  pip install requests

Usage rapide :
    from payment_client import PaymentClient

    client = PaymentClient("https://ton-projet.vercel.app", "TA_CLE_API")

    # 1. Verifier qu'un paiement existe
    tx = client.verify(operator="TELMA_MVOLA", amount=4150, reference="12597480761")
    if tx and tx["status"] == "UNUSED":
        # 2. Le consommer (le lier a une commande, une seule fois)
        client.consume(operator="TELMA_MVOLA", reference="12597480761", order_id="CMD-1001")
"""

from __future__ import annotations
from typing import Optional
import requests


class PaymentError(Exception):
    pass


class AlreadyUsedError(PaymentError):
    """Le paiement a deja ete utilise (ou n'existe pas) lors du consume."""


class PaymentClient:
    def __init__(self, base_url: str, api_key: str, timeout: int = 15):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self._headers = {"Authorization": f"Bearer {api_key}"}

    def verify(
        self,
        operator: Optional[str] = None,
        amount: Optional[int] = None,
        reference: Optional[str] = None,
        msisdn: Optional[str] = None,
    ) -> Optional[dict]:
        """
        Cherche une transaction. Renvoie le dict transaction (avec 'status')
        si trouvee, sinon None. Fournis au moins un critere ; combine-les
        pour plus de securite (ex: montant + reference).
        """
        params = {
            "operator": operator,
            "amount": amount,
            "reference": reference,
            "msisdn": msisdn,
        }
        params = {k: v for k, v in params.items() if v is not None}

        r = requests.get(
            f"{self.base_url}/verify",
            params=params,
            headers=self._headers,
            timeout=self.timeout,
        )
        r.raise_for_status()
        data = r.json()
        if not data.get("found"):
            return None
        # On remonte le statut a cote des champs de la transaction
        tx = data["transaction"]
        tx["status"] = data.get("status")
        return tx

    def consume(self, operator: str, reference: str, order_id: str) -> dict:
        """
        Marque le paiement comme UTILISE et le lie a une commande.
        Idempotence cote serveur : si deja utilise -> AlreadyUsedError.
        """
        r = requests.post(
            f"{self.base_url}/transactions/consume",
            json={"operator": operator, "reference": reference, "order_id": order_id},
            headers=self._headers,
            timeout=self.timeout,
        )
        if r.status_code == 409:
            raise AlreadyUsedError("Transaction introuvable ou deja utilisee")
        r.raise_for_status()
        return r.json()

    def verify_and_consume(
        self,
        operator: str,
        amount: int,
        reference: str,
        order_id: str,
    ) -> dict:
        """
        Flux complet et sur pour un paiement : verifie le montant exact + la ref,
        puis consomme atomiquement. Renvoie la transaction si tout est ok.
        Leve PaymentError sinon.
        """
        tx = self.verify(operator=operator, amount=amount, reference=reference)
        if tx is None:
            raise PaymentError("Aucun paiement correspondant trouve")
        if tx["amount"] != amount:
            raise PaymentError(
                f"Montant incorrect: recu {tx['amount']} Ar, attendu {amount} Ar"
            )
        # consume refuse le double usage grace a la clause SQL status='UNUSED'
        self.consume(operator=operator, reference=reference, order_id=order_id)
        return tx


if __name__ == "__main__":
    # Petit test manuel (remplace les valeurs par les tiennes)
    import os

    client = PaymentClient(
        os.environ.get("API_BASE", "https://ton-projet.vercel.app"),
        os.environ.get("API_KEY", "TA_CLE_API"),
    )
    tx = client.verify(operator="TELMA_MVOLA", amount=4150, reference="12597480761")
    print("Resultat verify:", tx)
