"""
Exemple de site Python (Flask) qui valide une commande apres paiement.

Scenario :
  - Le client paye par MVola/Airtel sur ton numero.
  - Il saisit sur ton site le montant + la reference recue par SMS.
  - Ton site appelle ton API pour verifier, puis consomme le paiement.

Dependances : flask, requests  ->  pip install flask requests
Lancer       : python site_flask_example.py
"""

import os
from flask import Flask, request, jsonify
from payment_client import PaymentClient, PaymentError, AlreadyUsedError

app = Flask(__name__)

client = PaymentClient(
    base_url=os.environ.get("API_BASE", "https://ton-projet.vercel.app"),
    api_key=os.environ.get("API_KEY", "TA_CLE_API"),
)


@app.post("/checkout/confirm")
def confirm_payment():
    """
    Le client envoie : operator, amount, reference, order_id
    Exemple de corps JSON :
      {
        "operator": "TELMA_MVOLA",
        "amount": 4150,
        "reference": "12597480761",
        "order_id": "CMD-1001"
      }
    """
    data = request.get_json(force=True) or {}
    operator = data.get("operator")
    reference = data.get("reference")
    order_id = data.get("order_id")
    try:
        amount = int(data.get("amount"))
    except (TypeError, ValueError):
        return jsonify(ok=False, error="montant invalide"), 400

    if not all([operator, reference, order_id]):
        return jsonify(ok=False, error="operator, reference, order_id requis"), 400

    try:
        tx = client.verify_and_consume(
            operator=operator,
            amount=amount,
            reference=reference,
            order_id=order_id,
        )
    except AlreadyUsedError:
        return jsonify(ok=False, error="Paiement deja utilise"), 409
    except PaymentError as e:
        return jsonify(ok=False, error=str(e)), 402  # Payment Required
    except Exception as e:  # erreur reseau / API
        return jsonify(ok=False, error=f"service indisponible: {e}"), 503

    # Ici : marque la commande comme payee dans TA base, livre le produit, etc.
    return jsonify(
        ok=True,
        message="Paiement confirme",
        order_id=order_id,
        amount=tx["amount"],
        payer=tx.get("sender_name") or tx.get("sender_msisdn"),
        reference=tx["reference"],
    )


if __name__ == "__main__":
    app.run(port=5000, debug=True)
