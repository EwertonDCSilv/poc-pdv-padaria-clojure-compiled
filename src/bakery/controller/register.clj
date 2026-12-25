;; bakery.controller.register — PDV do balcão: abertura, vendas, PIX, sangria,
;; suprimento e fechamento do caixa (HTTP). As regras e as transações ficam em
;; bakery.services.register e bakery.services.sales.
;;
;; O PDV trabalha num terminal (caixa físico) de uma loja, guardado na sessão.
;; Com um único terminal ativo na rede, ele é escolhido sozinho; com vários, a
;; pessoa escolhe em /register/terminal. Cada terminal tem o próprio caixa.
(ns bakery.controller.register
  (:require [clojure.string :as str]
            [bakery.controller.products :refer [id-param]]
            [bakery.controller.users :as users]
            [bakery.util.money :as d]
            [bakery.util.documents :as documents]
            [bakery.http.response :as resp]
            [bakery.model.promotion :as promotion]
            [bakery.model.sale :as sale]
            [bakery.util.pix :as pix]
            [bakery.util.qrcode :as qrcode]
            [bakery.repository.register :as repo]
            [bakery.repository.stores :as stores]
            [bakery.repository.products :as products]
            [bakery.repository.promotions :as promotions]
            [bakery.repository.users :as repo-users]
            [bakery.repository.sales :as sales]
            [bakery.services.register :as service]
            [bakery.services.sales :as service-sales]
            [bakery.view.register :as view]
            [bakery.view.products :as view-products]))

(def messages
  {"opened" "Caixa aberto. Boas vendas!"
   "recorded" "Venda registrada."
   "pix-confirmed" "Pagamento PIX confirmado."
   "cancelled" "Venda cancelada e estoque devolvido."
   "withdrawal" "Sangria registrada."
   "deposit" "Suprimento registrado."
   "closed" "Caixa fechado. O resumo vai por e-mail para o gerente."
   "terminal" "Terminal escolhido."
   "already-open" "Este terminal já tem um caixa aberto."
   "invalid-terminal" "Escolha um terminal ativo."
   "no-register" "Abra o caixa antes de vender."
   "conflict" "A venda mudou enquanto você agia; confira e tente de novo."
   "invalid-movement" "Sangria/suprimento: informe um valor maior que zero e o motivo."
   "pix-pending" "Há vendas PIX pendentes: confirme ou cancele antes de fechar."
   "invalid-float" "Fundo de troco inválido: use números, como 100,00."
   "invalid-count" "Informe o dinheiro contado na gaveta, como 150,00."})

(def ^:private alerts
  #{"already-open" "invalid-terminal" "no-register" "conflict" "invalid-movement" "pix-pending" "invalid-float" "invalid-count"})

(defn- with-message
  [data req]
  (let [m (get-in req [:query :msg])]
    (assoc data :msg m :message (get messages m) :alert (contains? alerts m))))

(defn- screen-methods [] (mapv (fn [[v r]] {:value v :label r}) sale/payment-methods))

(def ^:private reconciliation service/reconciliation)

;; ------------------------------------------------------------ terminal

(defn- token [req] (get-in req [:cookies users/session-cookie]))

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
            (repo-users/choose-terminal! (:db req) (token req) (:id t))
            (select-keys t [:id :name :store_id :store])))))))

(defn- with-terminal
  "Chama (f terminal) ou leva à escolha do terminal."
  [req f]
  (if-let [t (session-terminal req)]
    (f t)
    (resp/redirect "/register/terminal")))

(defn- opened
  "Caixa aberto no terminal da sessão, ou nil."
  [req]
  (when-let [t (session-terminal req)]
    (repo/opened (:db req) (:id t))))

(defn terminals
  "GET /register/terminal — escolha do terminal deste PDV."
  [req]
  (let [data (with-message {:terminals (stores/active-terminals (:db req))
                             :current (:terminal_id (:user req))}
                            req)]
    (resp/page req 200 "register-terminal" data #(view/terminals (:user req) data))))

(defn choose-terminal
  "POST /register/terminal (terminal_id) — grava o terminal na sessão."
  [req]
  (let [id (some->> (get-in req [:form :terminal_id]) str (re-matches #"\d{1,18}") Long/parseLong)
        t (when id (stores/terminal (:db req) id))]
    (if (and t (:active t))
      (do (repo-users/choose-terminal! (:db req) (token req) (:id t))
          (resp/redirect "/register?msg=terminal"))
      (resp/redirect "/register/terminal?msg=invalid-terminal"))))

;; ------------------------------------------------------------ promoções

(defn- pos-promotions
  "Promoções ativas com a regra em texto, para o PDV e a prévia no React."
  [db]
  (mapv #(assoc % :rule (promotion/describe %)) (promotions/active db)))

;; ------------------------------------------------------------ páginas

(defn- pos-page
  [req status register extra]
  (let [db (:db req)
        data (with-message (merge {:register register
                                    :products (products/list-all db (:store_id register) "")
                                    :promotions (pos-promotions db)
                                    :now (service-sales/now)
                                    :payment_methods (screen-methods)
                                    :reconciliation (reconciliation db register nil)
                                    :movements (repo/movements db (:id register))
                                    :sales (sales/recent db (:id register) 8)
                                    :fields {} :errors {}}
                                   extra)
                            req)]
    (resp/page req status "register" data #(view/pdv (:user req) data))))

(defn index
  "GET /register — PDV quando o terminal tem caixa aberto; senão, abertura e
  histórico da loja."
  [req]
  (with-terminal
   req
   (fn [t]
     (if-let [c (repo/opened (:db req) (:id t))]
       (pos-page req 200 c {})
       (let [data (with-message {:terminal t :history (repo/history (:db req) (:store_id t) 10)} req)]
         (resp/page req 200 "closed-register" data #(view/closed (:user req) data)))))))

(defn open
  "POST /register/open (fundo) — abre o caixa do terminal da sessão."
  [req]
  (with-terminal
   req
   (fn [t]
     (let [text (str/trim (str (get-in req [:form :cash_float])))
           cash_float (if (str/blank? text) d/zero (d/normalize text))]
       (if (nil? cash_float)
         (resp/redirect "/register?msg=invalid-float")
         (if (= :already-open (service/open! (:db req) (:user req) t cash_float))
           (resp/redirect "/register?msg=already-open")
           (resp/redirect "/register?msg=opened")))))))

(defn sell
  "POST /register/sales — campos q_<id>, desconto, forma e recebido."
  [req]
  (let [t (session-terminal req)
        r (if t (service-sales/sell! (:db req) (:user req) (:id t) (:form req)) :no-register)]
    (cond
      (= :no-register r) (resp/redirect "/register?msg=no-register")
      (:id r) (resp/redirect (str "/register/sales/" (:id r) "?msg=recorded"))
      :else (if-let [c (opened req)]
              (pos-page req 422 c {:errors (:errors r) :fields (:form req)})
              (resp/redirect "/register?msg=no-register")))))

(defn- with-sale
  [req f]
  (if-let [v (some->> (id-param req) (sales/fetch (:db req)))]
    (f v)
    (resp/page req 404 "not-found" {} #(view-products/not-found (:user req)))))

(defn- charge-pix
  "Payload \"copia e cola\" e QR Code de uma venda PIX pendente."
  [req v]
  (when (= "PENDING" (:status v))
    (let [cfg (:config req)
          copy (pix/payload {:key (:pix-key cfg) :name (:pix-name cfg) :city (:pix-city cfg)
                              :value (:total v) :txid (:pix_txid v)})]
      {:copy_paste copy :qr (qrcode/generate copy) :receiver (:pix-name cfg) :key (:pix-key cfg)})))

(defn show-sale
  "GET /register/sales/:id — cupom da venda e, se PIX pendente, a cobrança."
  [req]
  (with-sale req (fn [v]
                   (let [data (with-message {:sale (-> v
                                                         (assoc :method_name (get sale/method-names (:method v))
                                                                :receipt_cpf (documents/mask-cpf (:cpf v)))
                                                         (dissoc :cpf))
                                              :pix (charge-pix req v)
                                              :can_cancel (service-sales/can-cancel? (:user req) v)}
                                             req)]
                     (resp/page req 200 "sale" data #(view/sale (:user req) data))))))

(defn confirm-pix
  "POST /register/sales/:id/pix — o atendente viu o PIX cair na conta."
  [req]
  (with-sale req (fn [v]
                   (let [ok (service-sales/confirm-pix! (:db req) (:user req) v)]
                     (resp/redirect (str "/register/sales/" (:id v) "?msg=" (if ok "pix-confirmed" "conflict")))))))

(defn cancel
  "POST /register/sales/:id/cancel (motivo) — devolve o estoque."
  [req]
  (with-sale
   req
   (fn [v]
     (let [reason (let [m (str/trim (str (get-in req [:form :reason])))] (if (str/blank? m) "cancelada no balcão" m))]
       (case (service-sales/cancel! (:db req) (:user req) v reason)
         :forbidden (resp/page req 403 "forbidden" {} #(view-products/forbidden (:user req)))
         :cancelled (resp/redirect (str "/register/sales/" (:id v) "?msg=cancelled"))
         (resp/redirect (str "/register/sales/" (:id v) "?msg=conflict")))))))

(defn post
  "POST /register/movements (kind withdrawal|deposit, value, reason)."
  [req]
  (let [{:keys [kind value reason]} (:form req)
        value (d/normalize value)
        reason (str/trim (str reason))
        c (opened req)]
    (cond
      (nil? c) (resp/redirect "/register?msg=no-register")
      (or (not (contains? service/movement-kinds kind)) (nil? value) (not (d/positive? value)) (str/blank? reason))
      (resp/redirect "/register?msg=invalid-movement")
      :else (let [ok (service/post! (:db req) (:user req) (:id c) {:kind kind :value value :reason reason})]
              (resp/redirect (str "/register?msg=" (if ok kind "no-register")))))))

(defn closing
  "GET /register/closing — conferência antes de fechar."
  [req]
  (if-let [c (opened req)]
    (let [db (:db req)
          data (with-message {:register c :reconciliation (reconciliation db c nil)
                               :pending_pix (repo/pending-pix db (:id c))
                               :movements (repo/movements db (:id c))}
                              req)]
      (resp/page req 200 "register-closing" data #(view/closing (:user req) data)))
    (resp/redirect "/register")))

(defn close
  "POST /register/close (counted, note)."
  [req]
  (let [counted (d/normalize (get-in req [:form :counted]))
        note (str/trim (str (get-in req [:form :note])))
        t (session-terminal req)]
    (cond
      (nil? counted) (resp/redirect "/register/closing?msg=invalid-count")
      (nil? t) (resp/redirect "/register")
      :else
      (let [r (service/close! (:db req) (:user req) (:id t) counted note
                               (:manager-email (:config req)))]
        (case r
          :no-register (resp/redirect "/register")
          :pix-pending (resp/redirect "/register/closing?msg=pix-pending")
          (resp/redirect (str "/register/" (:id r) "?msg=closed")))))))

(defn summary
  "GET /register/:id — resumo de um caixa (aberto ou fechado)."
  [req]
  (if-let [c (some->> (id-param req) (repo/fetch (:db req)))]
    (let [db (:db req)
          data (with-message {:register c :reconciliation (reconciliation db c (:counted_cash c))
                               :movements (repo/movements db (:id c))
                               :sales (sales/recent db (:id c) 200)}
                              req)]
      (resp/page req 200 "register-summary" data #(view/summary (:user req) data)))
    (resp/page req 404 "not-found" {} #(view-products/not-found (:user req)))))
