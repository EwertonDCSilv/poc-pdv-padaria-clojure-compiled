;; padaria.trace-test — contexto W3C sem SDK: leitura do traceparent,
;; propagação para a outbox e continuação no relay.
(ns padaria.trace-test
  (:require [padaria.log :as plog]
            [padaria.json :as json]
            [padaria.trace :as trace]
            [padaria.teste :refer [verificar]]))

(def ^:private cabecalho "00-abcdef0123456789abcdef0123456789-1234567890abcdef-01")

(defn- testar-leitura []
  (verificar "lê trace, span pai e flags" ["abcdef0123456789abcdef0123456789" "1234567890abcdef" "01"]
             (trace/ler-traceparent cabecalho))
  (verificar "recusa trace zerado" nil
             (trace/ler-traceparent "00-00000000000000000000000000000000-1234567890abcdef-01"))
  (verificar "recusa versão desconhecida e lixo" [nil nil nil]
             [(trace/ler-traceparent "ff-abcdef0123456789abcdef0123456789-1234567890abcdef-01")
              (trace/ler-traceparent "x") (trace/ler-traceparent nil)]))

(defn- testar-propagacao []
  (verificar "fora de requisição não há contexto" nil (trace/traceparent-atual))
  (let [[id visto] (trace/http {:method :post :headers {:traceparent cabecalho}}
                               (fn [id _span] [id (trace/traceparent-atual)]))
        [_ vid vpai vflags] (re-matches #"00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})" visto)]
    (verificar "requisição mantém o trace do cliente" "abcdef0123456789abcdef0123456789" id)
    (verificar "outbox recebe o mesmo trace" id vid)
    (verificar "outbox recebe um span próprio e as flags" [true "01"]
               [(and (= 16 (count vpai)) (not= "1234567890abcdef" vpai)) vflags]))
  (verificar "contexto some ao fim da requisição" nil (trace/traceparent-atual))
  (let [[id visto] (trace/http {:method :get :headers {}} (fn [id _] [id (trace/traceparent-atual)]))]
    (verificar "sem cabeçalho cria trace novo de 32 hex" true (boolean (re-matches #"[0-9a-f]{32}" id)))
    (verificar "e o propaga à outbox" id (first (trace/ler-traceparent visto)))))

(defn- testar-relay []
  (verificar "relay sem traceparent não inventa contexto" [nil nil]
             (trace/relay nil "kafka" "padaria.vendas" (fn [id saida] [id saida])))
  (verificar "relay sem SDK repassa o contexto recebido" ["abcdef0123456789abcdef0123456789" cabecalho cabecalho]
             (trace/relay cabecalho "kafka" "padaria.vendas"
                          (fn [id saida] [id saida (trace/traceparent-atual)])))
  (verificar "relay restaura o contexto anterior" nil (trace/traceparent-atual)))

(defn- testar-log []
  (let [l (json/ler (plog/linha "padaria-tarefas" "outbox.entregue" {:mensagem_id 7 :trace_id "abc"}))]
    (verificar "log JSON com serviço, evento e campos" ["padaria-tarefas" "outbox.entregue" 7 "abc"]
               ((juxt :servico :evento :mensagem_id :trace_id) l))
    (verificar "timestamp ISO-8601 em UTC" true (boolean (re-matches #"\d{4}-\d\d-\d\dT.*Z" (:timestamp l))))))

(defn testar []
  (testar-leitura)
  (testar-propagacao)
  (testar-relay)
  (testar-log))
