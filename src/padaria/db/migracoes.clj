;; padaria.db.migracoes — evolução versionada do esquema (papel do migratus).
;;
;; db/init.sql cria a versão base só na primeira subida do volume; as tabelas
;; novas chegam por aqui, aplicadas pelo binário web (e pelo de tarefas) ao
;; iniciar. Cada migração roda numa transação e fica registrada em
;; schema_migracoes. Um advisory lock do Postgres serializa binários que sobem
;; ao mesmo tempo. Migrações já aplicadas nunca são editadas: crie outra.
(ns padaria.db.migracoes
  (:require [padaria.db.postgres :as pg]))

(def ^:private trava
  "Chave do pg_advisory_lock que serializa a aplicação das migrações."
  7130401)

(def migracoes
  "Vetor de {:versao :descricao :sql}, em ordem crescente de versão."
  [{:versao 1
    :descricao "livro de estoque"
    :sql "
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
  SELECT id, 'entrada', estoque, estoque, 'saldo inicial (migração)' FROM produtos WHERE estoque > 0;"}
   {:versao 2
    :descricao "caixa, vendas de balcão e PIX"
    :sql "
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
);"}
   {:versao 3
    :descricao "encomendas"
    :sql "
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
CREATE INDEX IF NOT EXISTS encomendas_retirada ON encomendas (retirada_em);"}
   {:versao 4
    :descricao "outbox transacional, auditoria e tarefas diárias"
    :sql "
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
);"}
   {:versao 5
    :descricao "lojas, terminais, promoções, CPF na nota e limite de login"
    :sql "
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
CREATE INDEX IF NOT EXISTS login_falhas_email ON login_falhas (lower(email), criado_em);"}])

(defn pendentes
  "Migrações de `todas` com versão fora do conjunto `aplicadas`, em ordem."
  [todas aplicadas]
  (sort-by :versao (remove #(contains? aplicadas (:versao %)) todas)))

(defn- aplicadas
  [db]
  (into #{} (map :versao (pg/consultar db "SELECT versao FROM schema_migracoes" []))))

(defn- aplicar-uma!
  [db {:keys [versao descricao sql]}]
  (pg/transacao
   db
   (fn [tx]
     (pg/executar-script! tx sql)
     (pg/executar! tx "INSERT INTO schema_migracoes (versao, descricao) VALUES (CAST(? AS integer), ?)"
                   [versao descricao]))))

(defn aplicar!
  "Aplica as migrações pendentes e devolve o vetor das versões aplicadas
  agora (vazio quando o esquema já está em dia)."
  [db]
  (pg/executar-script! db (str "CREATE TABLE IF NOT EXISTS schema_migracoes ("
                               " versao INTEGER PRIMARY KEY, descricao VARCHAR(120) NOT NULL,"
                               " aplicada_em TIMESTAMPTZ NOT NULL DEFAULT now())"))
  (pg/consultar db "SELECT CAST(pg_advisory_lock(CAST(? AS bigint)) AS text) AS ok" [trava])
  (try
    (let [novas (pendentes migracoes (aplicadas db))]
      (doseq [m novas]
        (aplicar-uma! db m))
      (mapv :versao novas))
    (finally
      (pg/consultar db "SELECT pg_advisory_unlock(CAST(? AS bigint)) AS ok" [trava]))))
