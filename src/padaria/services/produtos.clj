;; padaria.services.produtos — cadastro de produtos e lançamentos manuais no
;; livro de estoque da loja.
;;
;; Cada operação grava os dados e a auditoria numa única transação. O estoque
;; é sempre o da loja `loja` ({:id :nome}) em que a sessão trabalha.
(ns padaria.services.produtos
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.produtos :as repo]))

(defn criar!
  "Cadastra o `produto` validado com o estoque inicial na loja. Devolve o id."
  [db usuario loja produto]
  (pg/transacao db
                (fn [tx]
                  (let [id (repo/criar! tx (:id loja) produto (:id usuario))]
                    (aud/registrar! tx usuario "produto.criar" "produto" id
                                    (str (:nome produto) " por " (:preco produto) ", estoque " (:estoque produto)))
                    id))))

(defn atualizar!
  "Atualiza o produto `atual` com `alterado` (validado); a diferença de
  estoque vira um ajuste no livro da loja."
  [db usuario loja atual alterado]
  (pg/transacao db
                (fn [tx]
                  (repo/atualizar! tx (:id loja) (:id atual) alterado (:id usuario))
                  (aud/registrar! tx usuario "produto.atualizar" "produto" (:id atual)
                                  (str (:nome alterado) " por " (:preco alterado)
                                       ", estoque " (:estoque atual) " -> " (:estoque alterado))))))

(defn excluir!
  "Remove o produto `p` e audita."
  [db usuario p]
  (pg/transacao db
                (fn [tx]
                  (repo/excluir! tx (:id p))
                  (aud/registrar! tx usuario "produto.excluir" "produto" (:id p) (:nome p)))))

(defn lancar!
  "Lança no livro da loja o movimento manual {:tipo :quantidade :motivo}
  (validado) do produto `p`. Devolve {:saldo s} ou {:sem-estoque saldo} se
  o saldo ficaria negativo (nada gravado)."
  [db usuario loja p {:keys [tipo quantidade motivo]}]
  (try
    (pg/transacao db
                  (fn [tx]
                    (let [saldo (estoque/movimentar! tx {:produto-id (:id p) :loja-id (:id loja)
                                                         :quantidade quantidade :tipo tipo
                                                         :motivo motivo :usuario-id (:id usuario)})]
                      (aud/registrar! tx usuario (str "estoque." tipo) "produto" (:id p)
                                      (str (:nome p) " · " (:nome loja) ": " quantidade
                                           " (saldo " saldo ") — " motivo))
                      {:saldo saldo})))
    (catch Exception e
      (if (= :estoque-insuficiente (:kind (ex-data e)))
        {:sem-estoque (:saldo (ex-data e))}
        (throw e)))))
