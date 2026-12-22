-- V8: rede, regiões, dados da loja e estoque por loja.
--
-- O saldo sai de produtos.estoque e vai para estoque_lojas, com uma linha por
-- produto em cada loja. Gatilhos criam as linhas quando nasce um produto ou
-- uma loja, então toda consulta pode usar JOIN sem COALESCE. O saldo antigo
-- fica na Matriz (a loja de menor id, a mesma da V5), assim como os
-- movimentos e os pedidos do iFood já gravados.

CREATE TABLE IF NOT EXISTS redes (
  id         BIGSERIAL    PRIMARY KEY,
  nome       VARCHAR(80)  NOT NULL,
  criado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
INSERT INTO redes (nome) SELECT 'Rede' WHERE NOT EXISTS (SELECT 1 FROM redes);

CREATE TABLE IF NOT EXISTS regioes (
  id         BIGSERIAL    PRIMARY KEY,
  rede_id    BIGINT       NOT NULL REFERENCES redes (id),
  nome       VARCHAR(60)  NOT NULL,
  criado_em  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS regioes_nome_unico ON regioes (rede_id, lower(nome));
INSERT INTO regioes (rede_id, nome)
  SELECT min(id), 'Sem região' FROM redes HAVING NOT EXISTS (SELECT 1 FROM regioes);

ALTER TABLE lojas ADD COLUMN IF NOT EXISTS regiao_id BIGINT REFERENCES regioes (id);
UPDATE lojas SET regiao_id = (SELECT min(id) FROM regioes) WHERE regiao_id IS NULL;
ALTER TABLE lojas ALTER COLUMN regiao_id SET NOT NULL;
ALTER TABLE lojas ADD COLUMN IF NOT EXISTS endereco VARCHAR(160);
ALTER TABLE lojas ADD COLUMN IF NOT EXISTS fuso VARCHAR(40) NOT NULL DEFAULT 'America/Sao_Paulo';
ALTER TABLE lojas ADD COLUMN IF NOT EXISTS abre TIME;
ALTER TABLE lojas ADD COLUMN IF NOT EXISTS fecha TIME;
ALTER TABLE lojas ADD CONSTRAINT lojas_horario CHECK (abre IS NULL OR fecha IS NULL OR abre < fecha);
CREATE INDEX IF NOT EXISTS lojas_regiao ON lojas (regiao_id);

CREATE TABLE IF NOT EXISTS estoque_lojas (
  loja_id     BIGINT   NOT NULL REFERENCES lojas (id),
  produto_id  BIGINT   NOT NULL REFERENCES produtos (id) ON DELETE CASCADE,
  estoque     INTEGER  NOT NULL DEFAULT 0 CHECK (estoque >= 0),
  PRIMARY KEY (loja_id, produto_id)
);
CREATE INDEX IF NOT EXISTS estoque_lojas_produto ON estoque_lojas (produto_id);

INSERT INTO estoque_lojas (loja_id, produto_id, estoque)
  SELECT l.id, p.id, CASE WHEN l.id = (SELECT min(id) FROM lojas) THEN p.estoque ELSE 0 END
  FROM produtos p CROSS JOIN lojas l
  ON CONFLICT DO NOTHING;
ALTER TABLE produtos DROP COLUMN estoque;

CREATE OR REPLACE FUNCTION estoque_do_produto_novo() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO estoque_lojas (loja_id, produto_id) SELECT id, NEW.id FROM lojas ON CONFLICT DO NOTHING;
  RETURN NULL;
END $$;
CREATE OR REPLACE FUNCTION estoque_da_loja_nova() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO estoque_lojas (loja_id, produto_id) SELECT NEW.id, id FROM produtos ON CONFLICT DO NOTHING;
  RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS produtos_estoque_lojas ON produtos;
CREATE TRIGGER produtos_estoque_lojas AFTER INSERT ON produtos
  FOR EACH ROW EXECUTE FUNCTION estoque_do_produto_novo();
DROP TRIGGER IF EXISTS lojas_estoque_lojas ON lojas;
CREATE TRIGGER lojas_estoque_lojas AFTER INSERT ON lojas
  FOR EACH ROW EXECUTE FUNCTION estoque_da_loja_nova();

ALTER TABLE movimentos_estoque ADD COLUMN IF NOT EXISTS loja_id BIGINT REFERENCES lojas (id);
UPDATE movimentos_estoque SET loja_id = (SELECT min(id) FROM lojas) WHERE loja_id IS NULL;
ALTER TABLE movimentos_estoque ALTER COLUMN loja_id SET NOT NULL;
DROP INDEX IF EXISTS movimentos_estoque_produto;
CREATE INDEX IF NOT EXISTS movimentos_estoque_loja_produto
  ON movimentos_estoque (loja_id, produto_id, criado_em DESC, id DESC);

ALTER TABLE pedidos ADD COLUMN IF NOT EXISTS loja_id BIGINT REFERENCES lojas (id);
UPDATE pedidos SET loja_id = (SELECT min(id) FROM lojas) WHERE loja_id IS NULL;
ALTER TABLE pedidos ALTER COLUMN loja_id SET NOT NULL;
CREATE INDEX IF NOT EXISTS pedidos_loja_recebido_em ON pedidos (loja_id, recebido_em DESC);
