;; padaria.services.lojas — cadastro de lojas da rede e dos terminais (caixas
;; físicos) de cada loja, com auditoria.
(ns padaria.services.lojas
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.lojas :as repo]))

(defn criar!
  "Cadastra a loja `l` (validada). Devolve {:id id}, ou :repetida se o nome
  ou o CNPJ já existem."
  [db usuario l]
  (try
    (let [id (repo/criar! db l)]
      (aud/registrar! db usuario "loja.criar" "loja" id (str (:nome l) " · " (:regiao l)))
      {:id id})
    (catch Exception e
      (if (pg/violacao-unicidade? e)
        :repetida
        (throw e)))))

(defn criar-terminal!
  "Cadastra o terminal `nome` na loja `l`. Devolve {:id id}, ou :repetido se
  a loja já tem um terminal com esse nome."
  [db usuario l nome]
  (try
    (let [id (repo/criar-terminal! db (:id l) nome)]
      (aud/registrar! db usuario "terminal.criar" "terminal" id (str (:nome l) " · " nome))
      {:id id})
    (catch Exception e
      (if (pg/violacao-unicidade? e)
        :repetido
        (throw e)))))

(defn desativar-terminal!
  "Desativa o terminal `id` se ele não tiver caixa aberto. Devolve true se
  desativou."
  [db usuario id]
  (when (repo/desativar-terminal! db id)
    (aud/registrar! db usuario "terminal.desativar" "terminal" id nil)
    true))
