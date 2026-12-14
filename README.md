# Kajy Pay — Vérification automatique des paiements Mobile Money 🇲🇬

*Kajy* = « calcul / comptage » en malgache. Kajy Pay lit les SMS de
confirmation (MVola / Airtel Money / Orange Money), les envoie à une API,
et permet à ton site de vérifier un paiement (montant, numéro, référence).

Inspiré du modèle PayTrace (bKash/Nagad, Bangladesh), avec des améliorations :
parsing côté serveur, signature HMAC anti-falsification, anti-rejeu,
statut UNUSED/USED atomique, multi-base (MongoDB / Postgres).

```
android/   -> App "Kajy Pay" (Kotlin) : lit les SMS, POST au backend (envoi immédiat)
             UI français (défaut) + anglais, toggles par opérateur, stats du jour
backend/   -> API FastAPI (Python) déployable sur Vercel + MongoDB/Postgres
examples/  -> intégration côté site (client Python + exemple Flask)
```

## Sécurité du webhook (téléphone → serveur)
Chaque envoi du téléphone porte :
- `Authorization: Bearer <API_KEY>`
- `X-Timestamp` : epoch ms au moment de l'envoi
- `X-Signature` : `HMAC-SHA256(API_KEY, "<timestamp>.<corps JSON>")`

Le serveur recalcule la signature (comparaison à temps constant) et rejette
tout horodatage à plus de 10 min (`WEBHOOK_MAX_SKEW_MIN`) → impossible de
forger ou rejouer un paiement même en interceptant une requête.
L'app ne considère un envoi réussi que si la réponse est `2xx` **et**
`{"success": true}` (sinon file d'attente + renvoi).

## Choix de la base de données

Le backend supporte **plusieurs bases**, choisies par la variable
`DB_BACKEND` sur le serveur (jamais dans l'APK — voir la note de sécurité).

| `DB_BACKEND` | Base | Variables à définir |
|--------------|------|---------------------|
| `mongodb` (défaut) | MongoDB Atlas | `MONGODB_URI`, `MONGODB_DB` |
| `postgres` | Neon / Supabase | `DATABASE_URL` |

> ⚠️ **Sécurité :** ne mets jamais les identifiants de la base dans l'APK.
> L'APK ne connaît que l'URL de l'API + la clé. C'est le backend qui parle
> à la base. Changer de base = changer une variable sur Vercel, sans
> republier l'APK.

## 1. Base de données

### Option A — MongoDB (par défaut, recommandé)
1. Crée un cluster gratuit sur **MongoDB Atlas** (mongodb.com/atlas).
2. Autorise l'accès réseau (`0.0.0.0/0` pour Vercel) et crée un utilisateur.
3. Récupère l'URI `mongodb+srv://...`. Les collections et index se créent
   automatiquement au premier paiement (rien à exécuter).

### Option B — Postgres (Neon / Supabase)
1. Crée une base Postgres, récupère l'URL **poolée** (Neon `-pooler`,
   Supabase *Transaction pooler* port **6543**).
2. Exécute `backend/schema.sql` dans l'éditeur SQL.
3. Mets `DB_BACKEND=postgres` et décommente `psycopg` dans `requirements.txt`.

## 2. Backend sur Vercel

```bash
cd backend
npm i -g vercel        # si pas installé
vercel                 # suivre les étapes (lie le dossier backend)
```
Dans Vercel → Project → Settings → **Environment Variables**, ajoute :
- `API_KEY` = une longue chaîne aléatoire secrète
- `DB_BACKEND` = `mongodb` (ou `postgres`)
- MongoDB : `MONGODB_URI` + `MONGODB_DB`
- Postgres : `DATABASE_URL`

Puis `vercel --prod`. Teste :
```bash
curl https://TON-PROJET.vercel.app/
```

### Routes
- `POST /webhook/sms` — appelé par le téléphone (en-tête `Authorization: Bearer <API_KEY>`).
- `GET  /verify?operator=TELMA_MVOLA&amount=4150&reference=12597480761` — pour ton site.
- `GET  /transactions?limit=50&skip=0&operator=&status=` — liste paginée des paiements (tableau de bord / app).
- `GET  /stats` — totaux du jour (heure de Madagascar) + globaux.
- `POST /transactions/consume` `{operator, reference, order_id}` — marque le paiement comme utilisé (anti-rejeu).

## 3. APK Android (pro)

Fonctions : thème Material, service en avant-plan (notification "Paiements SMS
actif"), envoi immédiat à réception, file d'attente + renvoi auto, test de
connexion, compteurs d'état, liste des paiements (tirer pour actualiser),
demande d'exemption d'optimisation batterie. minSdk 26 (Android 8+).

1. Ouvre le dossier `android/` dans **Android Studio**.
2. Build → `Generate Signed Bundle / APK` → APK.
   (ou `./gradlew assembleRelease` en ligne de commande)
3. Installe l'APK sur le téléphone qui reçoit les SMS.
4. Dans l'app : renseigne **URL backend**, **Cle API**, un **ID appareil**,
   puis « Autoriser SMS ». Teste avec « Envoyer un SMS de test ».

### Important pour la fiabilité
- Désactive l'**optimisation batterie** pour l'app (Paramètres → Batterie →
  l'app → Sans restriction), sinon Android peut l'empêcher d'envoyer.
- Garde le téléphone branché sur un chargeur.
- Les SMS non-Mobile Money sont **ignorés** → l'app ne consomme des données
  que pour les vrais paiements (payload JSON minimal, envoi immédiat).

## 4. Opérateurs supportés
Les **3 opérateurs malgaches** sont parsés côté serveur (`backend/app/parsers.py`) :

| Opérateur | Expéditeur SMS | Particularités |
|-----------|----------------|----------------|
| Telma MVola | `MVola` | nom + raison inclus dans le SMS |
| Airtel Money | `AirtelMoney` | malgache, date/heure encodée dans la Ref (`REFCI...`) |
| Orange Money | `OrangeMoney` | date/heure encodée dans le Trans Id (`PPyymmdd.hhmm...`) |

Si un opérateur change le format de ses SMS, il suffit de mettre à jour le
regex côté serveur — **pas besoin de republier l'APK** (le SMS brut est
conservé en base dans `raw_body` pour re-parser au besoin).
