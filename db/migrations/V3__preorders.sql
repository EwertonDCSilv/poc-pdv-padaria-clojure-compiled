-- V3: encomendas.
-- Extraída de padaria.db.migracoes (schema_migracoes) na adoção do Flyway.
-- Migrações aplicadas nunca são editadas: crie outra versão.
CREATE TABLE IF NOT EXISTS encomendas (
  id           BIGSERIAL     PRIMARY KEY,
  cliente      VARCHAR(120)  NOT NULL,
  telefone     VARCHAR(20)   NOT NULL,
  email        VARCHAR(160),
  descricao    VARCHAR(500)  NOT NULL,
  valor        NUMERIC(10,2) NOT NULL CHECK (valor > 0),
  sinal        NUMERIC(10,2) NOT NULL DEFAULT 0 CHECK (sinal >= 0 AND sinal <= valor),
  retirada_em  TIMESTAMPTZ   NOT NULL,
  status       VARCHAR(14)   NOT NULL DEFAULT 'AGENDADA'
               CHECK (status IN ('AGENDADA', 'EM_PRODUCAO', 'PRONTA', 'ENTREGUE', 'CANCELADA')),
  observacao   VARCHAR(300),
  criado_por   BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  criado_em    TIMESTAMPTZ   NOT NULL DEFAULT now(),
  lembrete_em  TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS encomendas_retirada ON encomendas (retirada_em);
