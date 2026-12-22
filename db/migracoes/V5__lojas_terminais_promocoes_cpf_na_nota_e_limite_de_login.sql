-- V5: lojas, terminais, promoções, CPF na nota e limite de login.
-- Extraída de padaria.db.migracoes (schema_migracoes) na adoção do Flyway.
-- Migrações aplicadas nunca são editadas: crie outra versão.
CREATE TABLE IF NOT EXISTS lojas (
  id         BIGSERIAL    PRIMARY KEY,
  nome       VARCHAR(80)  NOT NULL,
  cnpj       CHAR(14),
  cidade     VARCHAR(80)  NOT NULL DEFAULT 'São Paulo',
  criado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS lojas_nome_unico ON lojas (lower(nome));
CREATE UNIQUE INDEX IF NOT EXISTS lojas_cnpj_unico ON lojas (cnpj) WHERE cnpj IS NOT NULL;

CREATE TABLE IF NOT EXISTS terminais (
  id         BIGSERIAL    PRIMARY KEY,
  loja_id    BIGINT       NOT NULL REFERENCES lojas (id),
  nome       VARCHAR(40)  NOT NULL,
  ativo      BOOLEAN      NOT NULL DEFAULT true,
  criado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS terminais_nome_unico ON terminais (loja_id, lower(nome));

-- Os dados existentes passam a ser da loja Matriz, no terminal Caixa 1.
INSERT INTO lojas (nome) SELECT 'Matriz' WHERE NOT EXISTS (SELECT 1 FROM lojas);
INSERT INTO terminais (loja_id, nome)
  SELECT min(id), 'Caixa 1' FROM lojas HAVING NOT EXISTS (SELECT 1 FROM terminais);

ALTER TABLE caixas ADD COLUMN IF NOT EXISTS terminal_id BIGINT REFERENCES terminais (id);
UPDATE caixas SET terminal_id = (SELECT min(id) FROM terminais) WHERE terminal_id IS NULL;
ALTER TABLE caixas ALTER COLUMN terminal_id SET NOT NULL;
DROP INDEX IF EXISTS caixas_um_aberto;
CREATE UNIQUE INDEX IF NOT EXISTS caixas_um_aberto_por_terminal ON caixas (terminal_id) WHERE fechado_em IS NULL;

ALTER TABLE sessoes ADD COLUMN IF NOT EXISTS terminal_id BIGINT REFERENCES terminais (id) ON DELETE SET NULL;

ALTER TABLE vendas ADD COLUMN IF NOT EXISTS loja_id BIGINT REFERENCES lojas (id);
UPDATE vendas v SET loja_id = t.loja_id FROM caixas c JOIN terminais t ON t.id = c.terminal_id
  WHERE c.id = v.caixa_id AND v.loja_id IS NULL;
ALTER TABLE vendas ALTER COLUMN loja_id SET NOT NULL;
ALTER TABLE vendas ADD COLUMN IF NOT EXISTS cpf CHAR(11);
ALTER TABLE vendas ADD COLUMN IF NOT EXISTS desconto_promocoes NUMERIC(10,2) NOT NULL DEFAULT 0
  CHECK (desconto_promocoes >= 0);
CREATE INDEX IF NOT EXISTS vendas_loja_criado_em ON vendas (loja_id, criado_em);
ALTER TABLE venda_itens ADD COLUMN IF NOT EXISTS desconto NUMERIC(10,2) NOT NULL DEFAULT 0 CHECK (desconto >= 0);
ALTER TABLE venda_itens ADD COLUMN IF NOT EXISTS promocao VARCHAR(80);

CREATE TABLE IF NOT EXISTS promocoes (
  id           BIGSERIAL     PRIMARY KEY,
  nome         VARCHAR(80)   NOT NULL,
  tipo         VARCHAR(12)   NOT NULL CHECK (tipo IN ('leve_pague', 'horario')),
  produto_id   BIGINT        REFERENCES produtos (id) ON DELETE CASCADE,
  categoria    VARCHAR(60),
  leve         INTEGER,
  pague        INTEGER,
  percentual   NUMERIC(5,2),
  hora_inicio  INTEGER,
  hora_fim     INTEGER,
  inicio       DATE,
  fim          DATE,
  ativa        BOOLEAN       NOT NULL DEFAULT true,
  criado_por   BIGINT        REFERENCES usuarios (id) ON DELETE SET NULL,
  criado_em    TIMESTAMPTZ   NOT NULL DEFAULT now(),
  CHECK ((tipo = 'leve_pague' AND produto_id IS NOT NULL AND pague >= 1 AND leve > pague)
      OR (tipo = 'horario' AND percentual > 0 AND percentual <= 90
          AND hora_inicio >= 0 AND hora_fim <= 24 AND hora_inicio < hora_fim)),
  CHECK (fim IS NULL OR inicio IS NULL OR fim >= inicio)
);

CREATE TABLE IF NOT EXISTS login_falhas (
  id         BIGSERIAL     PRIMARY KEY,
  email      VARCHAR(160)  NOT NULL,
  criado_em  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS login_falhas_email ON login_falhas (lower(email), criado_em);
