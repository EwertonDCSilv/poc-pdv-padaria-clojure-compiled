-- V2: caixa, vendas de balcão e PIX.
-- Extraída de padaria.db.migracoes (schema_migracoes) na adoção do Flyway.
-- Migrações aplicadas nunca são editadas: crie outra versão.
CREATE TABLE IF NOT EXISTS caixas (
  id                BIGSERIAL     PRIMARY KEY,
  aberto_por        BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  aberto_em         TIMESTAMPTZ   NOT NULL DEFAULT now(),
  fundo_troco       NUMERIC(10,2) NOT NULL CHECK (fundo_troco >= 0),
  fechado_por       BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  fechado_em        TIMESTAMPTZ,
  esperado_dinheiro NUMERIC(10,2),
  contado_dinheiro  NUMERIC(10,2),
  observacao        VARCHAR(300)
);
CREATE UNIQUE INDEX IF NOT EXISTS caixas_um_aberto ON caixas ((fechado_em IS NULL)) WHERE fechado_em IS NULL;

CREATE TABLE IF NOT EXISTS caixa_movimentos (
  id          BIGSERIAL     PRIMARY KEY,
  caixa_id    BIGINT        NOT NULL REFERENCES caixas (id),
  tipo        VARCHAR(12)   NOT NULL CHECK (tipo IN ('sangria', 'suprimento')),
  valor       NUMERIC(10,2) NOT NULL CHECK (valor > 0),
  motivo      VARCHAR(200)  NOT NULL,
  usuario_id  BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  criado_em   TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS vendas (
  id            BIGSERIAL     PRIMARY KEY,
  caixa_id      BIGINT        NOT NULL REFERENCES caixas (id),
  usuario_id    BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  subtotal      NUMERIC(10,2) NOT NULL,
  desconto      NUMERIC(10,2) NOT NULL DEFAULT 0 CHECK (desconto >= 0),
  total         NUMERIC(10,2) NOT NULL CHECK (total >= 0),
  forma         VARCHAR(12)   NOT NULL CHECK (forma IN ('dinheiro', 'debito', 'credito', 'pix')),
  recebido      NUMERIC(10,2),
  troco         NUMERIC(10,2),
  status        VARCHAR(12)   NOT NULL CHECK (status IN ('PAGA', 'PENDENTE', 'CANCELADA')),
  pix_txid      VARCHAR(25),
  criado_em     TIMESTAMPTZ   NOT NULL DEFAULT now(),
  cancelada_em  TIMESTAMPTZ,
  cancelada_por BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  motivo_cancelamento VARCHAR(200)
);
CREATE INDEX IF NOT EXISTS vendas_caixa ON vendas (caixa_id, id DESC);
CREATE INDEX IF NOT EXISTS vendas_criado_em ON vendas (criado_em);

CREATE TABLE IF NOT EXISTS venda_itens (
  id             BIGSERIAL     PRIMARY KEY,
  venda_id       BIGINT        NOT NULL REFERENCES vendas (id) ON DELETE CASCADE,
  produto_id     BIGINT        REFERENCES produtos (id) ON DELETE SET NULL,
  nome           VARCHAR(120)  NOT NULL,
  quantidade     INTEGER       NOT NULL CHECK (quantidade > 0),
  preco_unitario NUMERIC(10,2) NOT NULL
);
