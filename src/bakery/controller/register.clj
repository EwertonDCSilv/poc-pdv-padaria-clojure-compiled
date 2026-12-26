;; bakery.controller.register — PDV do balcão: abertura, vendas, PIX, sangria,
;; suprimento e fechamento do caixa (HTTP). As regras e as transações ficam em
;; bakery.services.register e bakery.services.sales.
;;
;; O PDV trabalha num terminal (caixa físico) de uma loja, guardado na sessão.
;; Com um único terminal ativo na rede, ele é escolhido sozinho; com vários, a
;; API responde 409 terminal-required até a escolha em PUT
;; /api/session/terminal. Cada terminal tem o próprio caixa.
(ns bakery.controller.register
  (:require [clojure.string :as str]
            [bakery.controller.products :refer [id-param]]
            [bakery.controller.session :as session]
            [bakery.util.money :as d]
            [bakery.util.documents :as documents]
            [bakery.http.response :as resp]
            [bakery.util.pix :as pix]
            [bakery.util.qrcode :as qrcode]
            [bakery.repository.register :as repo]
            [bakery.repository.stores :as stores]
            [bakery.repository.products :as products]
            [bakery.repository.promotions :as promotions]
            [bakery.repository.users :as repo-users]
            [bakery.repository.sales :as sales]
            [bakery.services.register :as service]
            [bakery.services.sales :as service-sales]))

(def ^:private reconciliation service/reconciliation)

(defn- no-register []
  (resp/conflict "no-register" "Abra o caixa antes de vender."))

;; ------------------------------------------------------------ terminal

(defn- session-terminal
  "Terminal do PDV desta sessão ({:id :name :store_id :store}), ou nil. Sem
  escolha e com um único terminal ativo na rede, escolhe-o e grava na sessão."
  [req]
  (let [u (:user req)]
    (if (:terminal_id u)
      {:id (:terminal_id u) :name (:terminal u) :store_id (:store_id u) :store (:store u)}
      (let [active (stores/active-terminals (:db req))]
        (when (= 1 (count active))
          (let [t (first active)]
            (repo-users/choose-terminal! (:db req) (session/token req) (:id t))
            (select-keys t [:id :name :store_id :store])))))))

(defn- with-terminal
  "Chama (f terminal) ou responde 409 terminal-required."
  [req f]
  (if-let [t (session-terminal req)]
    (f t)
    (resp/conflict "terminal-required" "Escolha o terminal deste PDV.")))

(defn- opened
  "Caixa aberto no terminal da sessão, ou nil."
  [req]
  (when-let [t (session-terminal req)]
    (repo/opened (:db req) (:id t))))

(defn terminals
  "GET /api/terminals — terminais ativos da rede, para a escolha do PDV, e o
  terminal atual da sessão."
  [req]
  (resp/ok {:terminals (stores/active-terminals (:db req))
            :current (:terminal_id (:user req))}))

;; ------------------------------------------------------------ caixa

(defn- pos-data
  "Tudo que o PDV precisa com o caixa `register` aberto."
  [db register]
  {:register register
   :products (products/list-all db (:store_id register) "")
   :promotions (promotions/active db)
   :now (service-sales/now)
   :reconciliation (reconciliation db register nil)
   :movements (repo/movements db (:id register))
   :sales (sales/recent db (:id register) 8)})

(defn show
  "GET /api/register — o caixa do terminal da sessão: aberto, com catálogo,
  promoções e conferência; ou fechado (register null), com os últimos
  fechamentos da loja."
  [req]
  (with-terminal
   req
   (fn [t]
     (let [db (:db req)]
       (resp/ok (assoc (if-let [c (repo/opened db (:id t))]
                         (pos-data db c)
                         {:register nil :history (repo/history db (:store_id t) 10)})
                       :terminal t))))))

(defn open
  "POST /api/register {cash_float} — abre o caixa do terminal da sessão; 409
  se ele já está aberto."
  [req]
  (with-terminal
   req
   (fn [t]
     (let [text (str/trim (str (get-in req [:input :cash_float])))
           cash_float (if (str/blank? text) d/zero (d/normalize text))]
       (cond
         (nil? cash_float) (resp/invalid {:cash_float "Fundo de troco inválido: use números, como 100,00."})
         (= :already-open (service/open! (:db req) (:user req) t cash_float))
         (resp/conflict "already-open" "Este terminal já tem um caixa aberto.")
         :else (resp/created {:register (repo/opened (:db req) (:id t))}))))))

(defn- sale-form
  "Campos que bakery.model.sale espera (q_<id>, discount, method, received,
  cpf) a partir do corpo {items: [{product_id, quantity}], ...}."
  [input]
  (reduce (fn [acc {:keys [product_id quantity]}]
            (if (re-matches #"\d{1,18}" (str product_id))
              (assoc acc (keyword (str "q_" product_id)) (str quantity))
              acc))
          (select-keys input [:discount :method :received :cpf])
          (if (vector? (:items input)) (:items input) [])))

(defn sell
  "POST /api/register/sales {items, discount, method, received, cpf} — 201
  com a venda; 422 com erros (inclusive estoque insuficiente)."
  [req]
  (let [t (session-terminal req)
        r (if t (service-sales/sell! (:db req) (:user req) (:id t) (sale-form (:input req))) :no-register)]
    (cond
      (= :no-register r) (no-register)
      (:id r) (resp/created {:sale (sales/fetch (:db req) (:id r))})
      :else (resp/invalid (:errors r)))))

(defn post
  "POST /api/register/movements {kind withdrawal|deposit, value, reason}."
  [req]
  (let [{:keys [kind value reason]} (:input req)
        amount (d/normalize value)
        reason (str/trim (str reason))
        c (opened req)
        errors (cond-> {}
                 (not (contains? service/movement-kinds kind)) (assoc :kind "Escolha sangria ou suprimento.")
                 (or (nil? amount) (not (d/positive? amount))) (assoc :value "Informe um valor maior que zero.")
                 (str/blank? reason) (assoc :reason "Informe o motivo."))]
    (cond
      (nil? c) (no-register)
      (seq errors) (resp/invalid errors)
      (service/post! (:db req) (:user req) (:id c) {:kind kind :value amount :reason reason})
      (resp/created {:movement {:kind kind :value amount :reason reason}})
      :else (no-register))))

(defn closing
  "GET /api/register/closing — conferência antes de fechar."
  [req]
  (if-let [c (opened req)]
    (let [db (:db req)]
      (resp/ok {:register c :reconciliation (reconciliation db c nil)
                :pending_pix (repo/pending-pix db (:id c))
                :movements (repo/movements db (:id c))}))
    (no-register)))

(defn close
  "POST /api/register/closing {counted, note} — fecha o caixa; 409 com PIX
  pendente ou sem caixa aberto."
  [req]
  (let [counted (d/normalize (get-in req [:input :counted]))
        note (str/trim (str (get-in req [:input :note])))
        t (session-terminal req)]
    (cond
      (nil? counted) (resp/invalid {:counted "Informe o dinheiro contado na gaveta, como 150,00."})
      (nil? t) (no-register)
      :else
      (let [r (service/close! (:db req) (:user req) (:id t) counted note
                               (:manager-email (:config req)))]
        (case r
          :no-register (no-register)
          :pix-pending (resp/conflict "pix-pending" "Há vendas PIX pendentes: confirme ou cancele antes de fechar.")
          (resp/created {:register {:id (:id r)}}))))))

(defn summary
  "GET /api/registers/:id — resumo de um caixa (aberto ou fechado)."
  [req]
  (if-let [c (some->> (id-param req) (repo/fetch (:db req)))]
    (let [db (:db req)]
      (resp/ok {:register c :reconciliation (reconciliation db c (:counted_cash c))
                :movements (repo/movements db (:id c))
                :sales (sales/recent db (:id c) 200)}))
    (resp/not-found)))

;; ------------------------------------------------------------ vendas

(defn- with-sale
  [req f]
  (if-let [v (some->> (id-param req) (sales/fetch (:db req)))]
    (f v)
    (resp/not-found)))

(defn- charge-pix
  "Payload \"copia e cola\" e QR Code de uma venda PIX pendente."
  [req v]
  (when (= "PENDING" (:status v))
    (let [cfg (:config req)
          copy (pix/payload {:key (:pix-key cfg) :name (:pix-name cfg) :city (:pix-city cfg)
                              :value (:total v) :txid (:pix_txid v)})]
      {:copy_paste copy :qr (qrcode/generate copy) :receiver (:pix-name cfg) :key (:pix-key cfg)})))

(defn- sale-body
  [req v]
  {:sale (-> v (assoc :receipt_cpf (documents/mask-cpf (:cpf v))) (dissoc :cpf))
   :pix (charge-pix req v)
   :can_cancel (service-sales/can-cancel? (:user req) v)})

(defn show-sale
  "GET /api/sales/:id — cupom da venda e, se PIX pendente, a cobrança. O CPF
  da nota sai mascarado."
  [req]
  (with-sale req #(resp/ok (sale-body req %))))

(defn- conflict []
  (resp/conflict "conflict" "A venda mudou enquanto você agia; confira e tente de novo."))

(defn confirm-pix
  "POST /api/sales/:id/pix-confirmation — o atendente viu o PIX cair na
  conta."
  [req]
  (with-sale req (fn [v]
                   (if (service-sales/confirm-pix! (:db req) (:user req) v)
                     (resp/ok (sale-body req (sales/fetch (:db req) (:id v))))
                     (conflict)))))

(defn cancel
  "POST /api/sales/:id/cancellation {reason} — devolve o estoque. Venda paga
  só um admin cancela."
  [req]
  (with-sale
   req
   (fn [v]
     (let [reason (let [m (str/trim (str (get-in req [:input :reason])))] (if (str/blank? m) "cancelada no balcão" m))]
       (case (service-sales/cancel! (:db req) (:user req) v reason)
         :forbidden (resp/error 403 "forbidden" "Cancelar venda paga exige um administrador.")
         :cancelled (resp/ok (sale-body req (sales/fetch (:db req) (:id v))))
         (conflict))))))
