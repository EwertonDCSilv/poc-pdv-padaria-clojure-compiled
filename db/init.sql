-- Esquema da padaria. Executado pelo Postgres apenas na primeira
-- inicialização do volume (docker-entrypoint-initdb.d); após mudar este
-- arquivo, recrie o banco com `make reset`.
-- Mudanças de esquema posteriores ficam em src/padaria/db/migracoes.clj e são
-- aplicadas na subida do web e do padaria-tarefas, sem recriar o volume.

CREATE TABLE IF NOT EXISTS produtos (
  id         BIGSERIAL     PRIMARY KEY,
  nome       VARCHAR(120)  NOT NULL,
  categoria  VARCHAR(60)   NOT NULL,
  preco      NUMERIC(10,2) NOT NULL CHECK (preco >= 0),
  estoque    INTEGER       NOT NULL DEFAULT 0 CHECK (estoque >= 0),
  criado_em  TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- Usuários do painel. senha_hash: pbkdf2-sha256$iteracoes$sal-hex$hash-hex.
CREATE TABLE IF NOT EXISTS usuarios (
  id          BIGSERIAL    PRIMARY KEY,
  nome        VARCHAR(120) NOT NULL,
  email       VARCHAR(160) NOT NULL,
  senha_hash  TEXT         NOT NULL,
  papel       VARCHAR(20)  NOT NULL CHECK (papel IN ('admin', 'atendente')),
  criado_em   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS usuarios_email_unico ON usuarios (lower(email));

-- Sessões de login (cookie HttpOnly com o token aleatório).
CREATE TABLE IF NOT EXISTS sessoes (
  token       CHAR(64)    PRIMARY KEY,
  usuario_id  BIGINT      NOT NULL REFERENCES usuarios (id) ON DELETE CASCADE,
  expira_em   TIMESTAMPTZ NOT NULL
);

-- Pedidos recebidos do iFood pelo tópico Kafka ifood.pedidos.
-- ifood_id único torna o consumo idempotente (entrega at-least-once).
CREATE TABLE IF NOT EXISTS pedidos (
  id           BIGSERIAL     PRIMARY KEY,
  ifood_id     VARCHAR(64)   NOT NULL UNIQUE,
  codigo       VARCHAR(16)   NOT NULL,
  cliente      VARCHAR(120)  NOT NULL,
  endereco     VARCHAR(240)  NOT NULL,
  subtotal     NUMERIC(10,2) NOT NULL,
  taxa_entrega NUMERIC(10,2) NOT NULL,
  total        NUMERIC(10,2) NOT NULL,
  status       VARCHAR(20)   NOT NULL DEFAULT 'RECEBIDO'
               CHECK (status IN ('RECEBIDO', 'CONFIRMADO', 'DESPACHADO', 'ENTREGUE', 'CANCELADO')),
  criado_no_ifood TIMESTAMPTZ NOT NULL,
  recebido_em  TIMESTAMPTZ   NOT NULL DEFAULT now(),
  kafka_particao INTEGER     NOT NULL,
  kafka_offset   BIGINT      NOT NULL
);

CREATE TABLE IF NOT EXISTS pedido_itens (
  id             BIGSERIAL     PRIMARY KEY,
  pedido_id      BIGINT        NOT NULL REFERENCES pedidos (id) ON DELETE CASCADE,
  produto_id     BIGINT        REFERENCES produtos (id) ON DELETE SET NULL,
  nome           VARCHAR(120)  NOT NULL,
  quantidade     INTEGER       NOT NULL CHECK (quantidade > 0),
  preco_unitario NUMERIC(10,2) NOT NULL
);

INSERT INTO produtos (nome, categoria, preco, estoque) VALUES
  ('Pão francês',        'Pães',    0.90, 200),
  ('Pão de queijo',      'Salgados', 4.50,  60),
  ('Sonho de creme',     'Doces',    7.00,  25),
  ('Bolo de fubá',       'Bolos',   28.00,   6),
  ('Café coado (200ml)', 'Bebidas',  5.00, 100);
