;; bakery.services.stores — cadastro de lojas da rede e dos terminais (caixas
;; físicos) de cada loja, com auditoria.
(ns bakery.services.stores
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.audit :as audit]
            [bakery.repository.stores :as repo]))

(defn create!
  "Cadastra a loja `l` (validada). Devolve {:id id}, ou :duplicate se o nome
  ou o CNPJ já existem."
  [db user l]
  (try
    (let [id (repo/create! db l)]
      (audit/record! db user "store.create" "store" id (str (:name l) " · " (:region l)))
      {:id id})
    (catch Exception e
      (if (pg/uniqueness-violation? e)
        :duplicate
        (throw e)))))

(defn create-terminal!
  "Cadastra o terminal `name` na loja `l`. Devolve {:id id}, ou :duplicate se
  a loja já tem um terminal com esse nome."
  [db user l name]
  (try
    (let [id (repo/create-terminal! db (:id l) name)]
      (audit/record! db user "terminal.create" "terminal" id (str (:name l) " · " name))
      {:id id})
    (catch Exception e
      (if (pg/uniqueness-violation? e)
        :duplicate
        (throw e)))))

(defn deactivate-terminal!
  "Desativa o terminal `id` se ele não tiver caixa aberto. Devolve true se
  desativou."
  [db user id]
  (when (repo/deactivate-terminal! db id)
    (audit/record! db user "terminal.deactivate" "terminal" id nil)
    true))
