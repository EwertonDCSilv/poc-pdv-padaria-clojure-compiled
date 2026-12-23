;; padaria.model.venda — regras do PDV: itens, desconto, pagamento e
;; conferência do caixa. Funções puras sobre dados (valores em strings
;; decimais, via padaria.util.dinheiro).
;;
;; O preço vem sempre do catálogo do banco, nunca do formulário. As promoções
;; vigentes (padaria.model.promocao) descontam cada item antes do desconto
;; manual, que incide sobre o valor já com promoção. A liquidação é um
;; multimétodo por forma de pagamento: dinheiro confere o valor recebido e
;; calcula o troco; PIX fica PENDENTE até a confirmação; cartões são pagos na
;; maquininha e entram como PAGA. O CPF na nota é opcional e conferido pelo
;; Caelum Stella (padaria.util.documentos).
(ns padaria.model.venda
  (:require [clojure.string :as str]
            [padaria.util.dinheiro :as d]
            [padaria.util.documentos :as documentos]
            [padaria.model.promocao :as promocao]))

(def formas
  "Formas de pagamento do balcão, na ordem exibida: [valor rótulo]."
  [["dinheiro" "Dinheiro"] ["debito" "Cartão de débito"] ["credito" "Cartão de crédito"] ["pix" "PIX"]])

(def nomes-formas (into {} formas))

(def ^:private max-quantidade 999)

(defn quantidades
  "Mapa produto-id -> quantidade a partir dos campos q_<id> do formulário.
  Ignora campos vazios, zero e não numéricos."
  [form]
  (reduce-kv (fn [acc k v]
               (let [[_ id] (re-matches #"q_(\d{1,18})" (name k))
                     v (str/trim (str v))]
                 (if (and id (re-matches #"\d{1,4}" v) (pos? (Long/parseLong v)))
                   (assoc acc (Long/parseLong id) (Long/parseLong v))
                   acc)))
             {}
             form))

(defn- item
  [catalogo [id quantidade]]
  (when-let [p (get catalogo id)]
    {:produto_id id :nome (:nome p) :categoria (:categoria p) :quantidade quantidade
     :preco_unitario (:preco p) :total (d/multiplicar (:preco p) quantidade)}))

(defn- erro-itens
  [qs itens]
  (cond
    (empty? qs) "Adicione ao menos um produto."
    (< (count itens) (count qs)) "Um dos produtos não está mais no catálogo."
    (some #(> (:quantidade %) max-quantidade) itens) (str "Use no máximo " max-quantidade " unidades por item.")
    :else nil))

(defn desconto
  "Desconto digitado como valor (\"2,00\") ou percentual (\"10%\") sobre
  `subtotal`. Devolve {:valor v} ou {:erro msg}."
  [texto subtotal]
  (let [t (str/trim (str texto))
        [_ pct] (re-matches #"(\d{1,2}(?:[.,]\d)?|100)\s*%" t)
        valor (cond
                (str/blank? t) d/zero
                pct (d/aplicar-percentual subtotal pct)
                :else (d/normalizar t))]
    (cond
      (nil? valor) {:erro "Desconto inválido: use 2,00 ou 10%."}
      (pos? (d/comparar valor subtotal)) {:erro "O desconto não pode passar do subtotal."}
      :else {:valor valor})))

(defmulti liquidar
  "Liquida a venda montada conforme a forma de pagamento. Devolve
  {:status \"PAGA\"|\"PENDENTE\" ...} ou {:erro msg}."
  (fn [venda _recebido] (:forma venda)))

(defmethod liquidar "dinheiro"
  [venda recebido]
  ;; O compilador nativo não aceita desestruturação nos parâmetros de
  ;; defmethod (vira chamada não resolvida); por isso o let.
  (let [total (:total venda)
        r (if (str/blank? (str recebido)) total (d/normalizar recebido))]
    (cond
      (nil? r) {:erro "Valor recebido inválido."}
      (neg? (d/comparar r total)) {:erro "O valor recebido é menor que o total."}
      :else {:status "PAGA" :recebido r :troco (d/subtrair r total)})))

(defmethod liquidar "pix"
  [_ _]
  {:status "PENDENTE"})

(defmethod liquidar :default
  [venda _]
  (if (contains? nomes-formas (:forma venda))
    {:status "PAGA"}
    {:erro "Escolha a forma de pagamento."}))

(defn cpf-na-nota
  "CPF digitado para a nota: {:cpf \"52998224725\"}, {:cpf nil} quando vazio
  ou {:erro msg} quando inválido."
  [texto]
  (cond
    (str/blank? (str texto)) {:cpf nil}
    (documentos/cpf-valido? texto) {:cpf (documentos/digitos texto)}
    :else {:erro "CPF inválido: confira os 11 dígitos."}))

(defn- erros-venda
  [{:keys [itens-erro desconto forma-erro liquidacao cpf]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:itens itens-erro]
           [:desconto (:erro desconto)]
           [:forma forma-erro]
           [:recebido (when-not forma-erro (:erro liquidacao))]
           [:cpf (:erro cpf)]]))

(defn montar
  "Valida o formulário do PDV contra `catalogo` (id -> produto do banco).
  `contexto` traz as promoções candidatas e o momento da venda: {:promocoes
  [...] :dia \"AAAA-MM-DD\" :hora 0-23}. Devolve {:venda v} com itens (cada
  um com :desconto e :promocao), subtotal, desconto_promocoes, desconto
  manual, total, forma, CPF e a liquidação (status, recebido, troco), ou
  {:erros e}."
  ([form catalogo] (montar form catalogo {}))
  ([form catalogo {:keys [promocoes dia hora]}]
   (let [qs (quantidades form)
         itens (promocao/aplicar (vec (keep #(item catalogo %) (sort-by first qs)))
                                 (or promocoes []) (or dia "") (or hora 0))
         subtotal (apply d/somar (map :total itens))
         promo (apply d/somar (map :desconto itens))
         liquido (d/subtrair subtotal promo)
         desc (desconto (:desconto form) liquido)
         total (d/subtrair liquido (or (:valor desc) d/zero))
         forma (str/trim (str (:forma form)))
         cpf (cpf-na-nota (:cpf form))
         venda {:itens itens :subtotal subtotal :desconto_promocoes promo
                :desconto (or (:valor desc) d/zero) :total total :forma forma :cpf (:cpf cpf)}
         liquidacao (liquidar venda (:recebido form))
         erros (erros-venda {:itens-erro (erro-itens qs itens) :desconto desc
                             :forma-erro (when-not (contains? nomes-formas forma) "Escolha a forma de pagamento.")
                             :liquidacao liquidacao :cpf cpf})]
     (if (empty? erros)
       {:venda (merge venda liquidacao)}
       {:erros erros}))))

(defn- soma-tipo
  [movimentos tipo]
  (apply d/somar (map :valor (filter #(= tipo (:tipo %)) movimentos))))

(defn fechamento
  "Conferência do caixa. `totais`: [{:forma :n :total}] das vendas PAGAS;
  `movimentos`: [{:tipo \"sangria\"|\"suprimento\" :valor}]. Com `contado`
  (dinheiro na gaveta), calcula a diferença (sobra positiva, falta negativa)."
  [{:keys [fundo totais movimentos contado]}]
  (let [por-forma (reduce (fn [acc {:keys [forma total]}] (assoc acc forma total)) {} totais)
        sangrias (soma-tipo movimentos "sangria")
        suprimentos (soma-tipo movimentos "suprimento")
        esperado (d/subtrair (d/somar fundo (get por-forma "dinheiro" d/zero) suprimentos) sangrias)]
    (cond-> {:fundo (d/somar fundo)
             :formas (mapv (fn [[f rotulo]] {:forma f :rotulo rotulo :total (get por-forma f d/zero)
                                            :n (or (some #(when (= f (:forma %)) (:n %)) totais) 0)})
                           formas)
             :total_vendas (apply d/somar (vals por-forma))
             :sangrias sangrias
             :suprimentos suprimentos
             :esperado_dinheiro esperado}
      contado (assoc :contado_dinheiro contado
                     :diferenca (d/subtrair contado esperado)))))
