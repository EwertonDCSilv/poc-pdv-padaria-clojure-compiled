-- V4: outbox transacional, auditoria e tarefas diárias.
-- Extraída de padaria.db.migracoes (schema_migracoes) na adoção do Flyway.
-- Migrações aplicadas nunca são editadas: crie outra versão.
CREATE TABLE IF NOT EXISTS outbox (
  id                BIGSERIAL    PRIMARY KEY,
  tipo              VARCHAR(10)  NOT NULL CHECK (tipo IN ('kafka', 'email')),
  destino           VARCHAR(200) NOT NULL,
  chave             VARCHAR(200),
  conteudo          TEXT         NOT NULL,
  criado_em         TIMESTAMPTZ  NOT NULL DEFAULT now(),
  enviado_em        TIMESTAMPTZ,
  tentativas        INTEGER      NOT NULL DEFAULT 0,
  proxima_tentativa TIMESTAMPTZ  NOT NULL DEFAULT now(),
  ultimo_erro       VARCHAR(500)
);
CREATE INDEX IF NOT EXISTS outbox_pendentes ON outbox (proxima_tentativa, id) WHERE enviado_em IS NULL;

CREATE TABLE IF NOT EXISTS auditoria (
  id           BIGSERIAL    PRIMARY KEY,
  usuario_id   BIGINT,
  usuario_nome VARCHAR(120),
  acao         VARCHAR(40)  NOT NULL,
  entidade     VARCHAR(30),
  entidade_id  BIGINT,
  detalhe      VARCHAR(500),
  criado_em    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS auditoria_recente ON auditoria (criado_em DESC, id DESC);

CREATE TABLE IF NOT EXISTS tarefas_execucoes (
  tarefa       VARCHAR(40)  NOT NULL,
  dia          DATE         NOT NULL,
  executada_em TIMESTAMPTZ  NOT NULL DEFAULT now(),
  PRIMARY KEY (tarefa, dia)
);
