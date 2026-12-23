;; padaria.model.promocao — promoções do PDV: validação do cadastro e cálculo
;; do desconto de cada item da venda. Funções puras sobre dados; valores
;; monetários em strings decimais (padaria.util.dinheiro).
;;
;; Tipos:
;;   leve_pague  "leve 3, pague 2" num produto: a cada `leve` unidades,
;;               `leve - pague` saem de graça;
;;   horario     percentual de desconto entre `hora_inicio` (inclusive) e
;;               `hora_fim` (exclusive), num produto, numa categoria ou na
;;               venda toda (pão do fim do dia).
;; Uma promoção pode ter vigência (`inicio`/`fim`, datas inclusivas). Cada
;; item recebe só a promoção de maior desconto; promoções não se acumulam.
(ns padaria.model.promocao
  (:require [clojure.string :as str]
            [padaria.util.dinheiro :as d]))

(def tipos
  "Tipos de promoção, na ordem exibida: [valor rótulo]."
  [["leve_pague" "Leve X, pague Y"] ["horario" "Desconto por horário"]])

(def nomes-tipos (into {} tipos))

(defn- texto [v] (str/trim (str v)))

(defn- inteiro
  "Inteiro de até 3 dígitos digitado em `v`, ou nil."
  [v]
  (let [t (texto v)]
    (when (re-matches #"\d{1,3}" t) (Long/parseLong t))))

(defn- id-opcional
  "Id numérico de `v`, nil quando vazio e :invalido quando não é número."
  [v]
  (let [t (texto v)]
    (cond
      (str/blank? t) nil
      (re-matches #"\d{1,18}" t) (Long/parseLong t)
      :else :invalido)))

(defn- dia
  "Data AAAA-MM-DD de `v`, nil quando vazio e :invalido em outro formato."
  [v]
  (let [t (texto v)]
    (cond
      (str/blank? t) nil
      (re-matches #"\d{4}-\d{2}-\d{2}" t) t
      :else :invalido)))

(defn- antes?
  "true quando a data `a` vem antes de `b` (AAAA-MM-DD compara como texto)."
  [a b]
  (neg? (compare a b)))

(defn- erros-leve-pague
  [{:keys [produto_id leve pague]}]
  (cond-> {}
    (not (integer? produto_id)) (assoc :produto_id "Escolha o produto da promoção.")
    (not (and leve (<= 2 leve) (<= leve 99))) (assoc :leve "Use de 2 a 99 unidades.")
    (not (and pague leve (<= 1 pague) (< pague leve))) (assoc :pague "Pague precisa ser ao menos 1 e menor que leve.")))

(defn- erros-horario
  [{:keys [produto_id percentual hora_inicio hora_fim]}]
  (cond-> {}
    (= :invalido produto_id) (assoc :produto_id "Produto inválido.")
    (not (and percentual (d/positivo? percentual) (<= (d/comparar percentual "90") 0)))
    (assoc :percentual "Use um percentual de 1 a 90.")
    (not (and hora_inicio (<= 0 hora_inicio) (<= hora_inicio 23))) (assoc :hora_inicio "Hora inicial de 0 a 23.")
    (not (and hora_fim hora_inicio (<= hora_fim 24) (< hora_inicio hora_fim)))
    (assoc :hora_fim "Hora final de 1 a 24, depois da inicial.")))

(defn- erros-gerais
  [{:keys [nome tipo inicio fim]}]
  (cond-> {}
    (str/blank? nome) (assoc :nome "Informe o nome da promoção.")
    (> (count nome) 80) (assoc :nome "Use no máximo 80 caracteres.")
    (not (contains? nomes-tipos tipo)) (assoc :tipo "Escolha o tipo da promoção.")
    (= :invalido inicio) (assoc :inicio "Use a data no formato AAAA-MM-DD.")
    (= :invalido fim) (assoc :fim "Use a data no formato AAAA-MM-DD.")
    (and (string? inicio) (string? fim) (antes? fim inicio)) (assoc :fim "O fim vem antes do início.")))

(defn- ler
  "Mapa da promoção a partir do formulário, ainda sem validar."
  [form]
  (let [tipo (texto (:tipo form))
        pct (texto (:percentual form))]
    {:nome (texto (:nome form))
     :tipo tipo
     :produto_id (id-opcional (:produto_id form))
     :categoria (let [c (texto (:categoria form))] (when-not (str/blank? c) c))
     :leve (inteiro (:leve form))
     :pague (inteiro (:pague form))
     :percentual (when-not (str/blank? pct) (d/normalizar pct))
     :hora_inicio (inteiro (:hora_inicio form))
     :hora_fim (inteiro (:hora_fim form))
     :inicio (dia (:inicio form))
     :fim (dia (:fim form))}))

(defn- so-do-tipo
  "Mantém só os campos que valem para o tipo da promoção."
  [p]
  (if (= "leve_pague" (:tipo p))
    (assoc p :categoria nil :percentual nil :hora_inicio nil :hora_fim nil)
    (assoc p :leve nil :pague nil)))

(defn validar
  "Valida o formulário de promoção. Devolve {:promocao p}, pronto para o
  banco, ou {:erros {campo mensagem} :campos form}."
  [form]
  (let [p (ler form)
        erros (merge (erros-gerais p)
                     (case (:tipo p)
                       "leve_pague" (erros-leve-pague p)
                       "horario" (erros-horario p)
                       {}))]
    (if (empty? erros)
      {:promocao (so-do-tipo p)}
      {:erros erros :campos form})))

(defn vigente?
  "true quando a promoção `p` vale no `dia` (AAAA-MM-DD) e na `hora` (0-23)."
  [p dia hora]
  (and (not (false? (:ativa p)))
       (or (nil? (:inicio p)) (not (antes? dia (:inicio p))))
       (or (nil? (:fim p)) (not (antes? (:fim p) dia)))
       (or (not= "horario" (:tipo p))
           (and (<= (:hora_inicio p) hora) (< hora (:hora_fim p))))))

(defn- aplica-a?
  "true quando a promoção `p` cobre o `item` (por produto ou categoria; uma
  promoção por horário sem produto nem categoria cobre a venda toda)."
  [p item]
  (cond
    (:produto_id p) (= (:produto_id p) (:produto_id item))
    (:categoria p) (= (:categoria p) (:categoria item))
    :else (= "horario" (:tipo p))))

(defn desconto-item
  "Desconto que a promoção `p` dá ao `item` ({:quantidade :preco_unitario
  :total}), em string decimal."
  [p item]
  (if (= "leve_pague" (:tipo p))
    (let [gratis (* (quot (:quantidade item) (:leve p)) (- (:leve p) (:pague p)))]
      (d/multiplicar (:preco_unitario item) gratis))
    (d/aplicar-percentual (:total item) (:percentual p))))

(defn- melhor
  "[desconto promoção] de maior desconto positivo entre `promocoes` para o
  item, ou nil."
  [promocoes item]
  (reduce (fn [atual p]
            (let [v (desconto-item p item)]
              (if (and (d/positivo? v) (or (nil? atual) (pos? (d/comparar v (first atual)))))
                [v p]
                atual)))
          nil
          (filter #(aplica-a? % item) promocoes)))

(defn aplicar
  "Acrescenta a cada item :desconto (string decimal) e :promocao (nome ou
  nil), escolhendo a promoção vigente de maior desconto no `dia` e na `hora`."
  [itens promocoes dia hora]
  (let [vigentes (filter #(vigente? % dia hora) promocoes)]
    (mapv (fn [item]
            (if-let [[v p] (melhor vigentes item)]
              (assoc item :desconto v :promocao (:nome p))
              (assoc item :desconto d/zero :promocao nil)))
          itens)))

(defn- percentual-curto
  "\"30.00\" -> \"30\", \"12.50\" -> \"12,5\"."
  [pct]
  (let [t (str pct)]
    (str/replace (if (str/includes? t ".") (str/replace (str/replace t #"0+$" "") #"\.$" "") t) "." ",")))

(defn descrever
  "Texto curto da regra: \"Leve 3, pague 2\" ou \"30% das 18h às 20h\"."
  [p]
  (if (= "leve_pague" (:tipo p))
    (str "Leve " (:leve p) ", pague " (:pague p))
    (str (percentual-curto (:percentual p)) "% das " (:hora_inicio p) "h às " (:hora_fim p) "h")))
