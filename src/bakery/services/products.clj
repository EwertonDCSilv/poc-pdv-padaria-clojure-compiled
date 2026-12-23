;; bakery.services.products — cadastro de produtos e lançamentos manuais no
;; livro de estoque da loja.
;;
;; Cada operação grava os dados e a auditoria numa única transação. O estoque
;; é sempre o da loja `store` ({:id :name}) em que a sessão trabalha.
(ns bakery.services.products
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.audit :as audit]
            [bakery.repository.stock :as stock]
            [bakery.repository.products :as repo]))

(defn create!
  "Cadastra o `product` validado com o estoque inicial na loja. Devolve o id."
  [db user store product]
  (pg/transaction db
                (fn [tx]
                  (let [id (repo/create! tx (:id store) product (:id user))]
                    (audit/record! tx user "product.create" "product" id
                                    (str (:name product) " por " (:price product) ", estoque " (:stock product)))
                    id))))

(defn update!
  "Atualiza o produto `current` com `changed` (validado); a diferença de
  estoque vira um ajuste no livro da loja."
  [db user store current changed]
  (pg/transaction db
                (fn [tx]
                  (repo/update! tx (:id store) (:id current) changed (:id user))
                  (audit/record! tx user "product.update" "product" (:id current)
                                  (str (:name changed) " por " (:price changed)
                                       ", estoque " (:stock current) " -> " (:stock changed))))))

(defn delete!
  "Remove o produto `p` e audita."
  [db user p]
  (pg/transaction db
                (fn [tx]
                  (repo/delete! tx (:id p))
                  (audit/record! tx user "product.delete" "product" (:id p) (:name p)))))

(defn post!
  "Lança no livro da loja o movimento manual {:kind :quantity :reason}
  (validado) do produto `p`. Devolve {:balance s} ou {:no-stock saldo} se
  o saldo ficaria negativo (nada gravado)."
  [db user store p {:keys [kind quantity reason]}]
  (try
    (pg/transaction db
                  (fn [tx]
                    (let [balance (stock/move! tx {:product-id (:id p) :store-id (:id store)
                                                         :quantity quantity :kind kind
                                                         :reason reason :user-id (:id user)})]
                      (audit/record! tx user (str "stock." kind) "product" (:id p)
                                      (str (:name p) " · " (:name store) ": " quantity
                                           " (saldo " balance ") — " reason))
                      {:balance balance})))
    (catch Exception e
      (if (= :insufficient-stock (:kind (ex-data e)))
        {:no-stock (:balance (ex-data e))}
        (throw e)))))
