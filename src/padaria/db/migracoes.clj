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
);"}])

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
