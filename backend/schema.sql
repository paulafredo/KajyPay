-- Base de données des transactions Mobile Money
-- A exécuter une fois sur ta base Postgres (Neon / Supabase / Vercel Postgres)

CREATE TABLE IF NOT EXISTS transactions (
  id            BIGSERIAL PRIMARY KEY,
  operator      VARCHAR(20)  NOT NULL,          -- 'TELMA_MVOLA' | 'AIRTEL' | 'ORANGE'
  amount        BIGINT       NOT NULL,          -- en Ariary, sans espaces
  sender_name   VARCHAR(120),                   -- NULL pour Airtel
  sender_msisdn VARCHAR(15),                    -- ex: 0345073991
  reason        VARCHAR(255),                   -- "transfer", "100"...
  balance       BIGINT,                         -- solde apres operation
  reference     VARCHAR(100) NOT NULL,          -- cle anti-doublon
  tx_time       TIMESTAMP,                      -- date/heure de la transaction
  raw_body      TEXT         NOT NULL,          -- SMS brut (preuve)
  device_id     VARCHAR(60),
  status        VARCHAR(20)  DEFAULT 'UNUSED',  -- UNUSED | USED
  order_id      VARCHAR(120),                   -- commande liee (quand consomme)
  created_at    TIMESTAMP    DEFAULT now(),
  UNIQUE (operator, reference)                  -- empeche de compter 2x le meme paiement
);

CREATE INDEX IF NOT EXISTS idx_tx_lookup
  ON transactions (operator, amount, status);

CREATE INDEX IF NOT EXISTS idx_tx_msisdn
  ON transactions (sender_msisdn);
