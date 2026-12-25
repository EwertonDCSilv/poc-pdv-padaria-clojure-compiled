;; bakery.observability.trace-test — testes unitários de bakery.trace.
(ns bakery.observability.trace-test
  (:require [bakery.test-support :refer [check]]
            [bakery.observability.trace :as trace]))

(def ^:private header "00-abcdef0123456789abcdef0123456789-1234567890abcdef-01")

(defn- test-read []
  (check "lê trace, span pai e flags" ["abcdef0123456789abcdef0123456789" "1234567890abcdef" "01"]
             (trace/parse-traceparent header))
  (check "recusa trace zerado" nil
             (trace/parse-traceparent "00-00000000000000000000000000000000-1234567890abcdef-01"))
  (check "recusa versão desconhecida e lixo" [nil nil nil]
             [(trace/parse-traceparent "ff-abcdef0123456789abcdef0123456789-1234567890abcdef-01")
              (trace/parse-traceparent "x") (trace/parse-traceparent nil)]))

(defn- test-propagation []
  (check "fora de requisição não há contexto" nil (trace/current-traceparent))
  (let [[id seen] (trace/http {:method :post :headers {:traceparent header}}
                               (fn [id _span] [id (trace/current-traceparent)]))
        [_ vid vpai vflags] (re-matches #"00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})" seen)]
    (check "requisição mantém o trace do cliente" "abcdef0123456789abcdef0123456789" id)
    (check "outbox recebe o mesmo trace" id vid)
    (check "outbox recebe um span próprio e as flags" [true "01"]
               [(and (= 16 (count vpai)) (not= "1234567890abcdef" vpai)) vflags]))
  (check "contexto some ao fim da requisição" nil (trace/current-traceparent))
  (let [[id seen] (trace/http {:method :get :headers {}} (fn [id _] [id (trace/current-traceparent)]))]
    (check "sem cabeçalho cria trace novo de 32 hex" true (boolean (re-matches #"[0-9a-f]{32}" id)))
    (check "e o propaga à outbox" id (first (trace/parse-traceparent seen)))))

(defn- test-relay []
  (check "relay sem traceparent não inventa contexto" [nil nil]
             (trace/relay nil "kafka" "bakery.sales" (fn [id output] [id output])))
  (check "relay sem SDK repassa o contexto recebido" ["abcdef0123456789abcdef0123456789" header header]
             (trace/relay header "kafka" "bakery.sales"
                          (fn [id output] [id output (trace/current-traceparent)])))
  (check "relay restaura o contexto anterior" nil (trace/current-traceparent)))

(defn run-tests
  "Executa os testes de bakery.trace."
  []
  (test-read)
  (test-propagation)
  (test-relay))
