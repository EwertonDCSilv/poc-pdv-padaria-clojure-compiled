-- V1: livro de estoque.
-- Extraída de padaria.db.migracoes (schema_migracoes) na adoção do Flyway.
-- Migrações aplicadas nunca são editadas: crie outra versão.
CREATE TABLE IF NOT EXISTS movimentos_estoque (
  id          BIGSERIAL    PRIMARY KEY,
  produto_id  BIGINT       NOT NULL REFERENCES produtos (id) ON DELETE CASCADE,
  tipo        VARCHAR(20)  NOT NULL CHECK (tipo IN ('entrada', 'perda', 'ajuste', 'venda', 'estorno', 'pedido', 'cancelamento')),
  quantidade  INTEGER      NOT NULL CHECK (quantidade <> 0),
  saldo       INTEGER      NOT NULL CHECK (saldo >= 0),
  motivo      VARCHAR(200),
  referencia  VARCHAR(40),
  usuario_id  BIGINT       REFERENCES usuarios (id) ON DELETE SET NULL,
  criado_em   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS movimentos_estoque_produto ON movimentos_estoque (produto_id, criado_em DESC, id DESC);
CREATE INDEX IF NOT EXISTS movimentos_estoque_referencia ON movimentos_estoque (referencia);
ALTER TABLE produtos ADD COLUMN IF NOT EXISTS estoque_minimo INTEGER NOT NULL DEFAULT 10 CHECK (estoque_minimo >= 0);
INSERT INTO movimentos_estoque (produto_id, tipo, quantidade, saldo, motivo)
  SELECT id, 'entrada', estoque, estoque, 'saldo inicial (migração)' FROM produtos WHERE estoque > 0;
