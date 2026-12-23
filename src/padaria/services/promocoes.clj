;; padaria.services.promocoes — cadastro das promoções que o PDV aplica sozinho
;; (leve X pague Y e desconto por horário), com auditoria.
(ns padaria.services.promocoes
  (:require [padaria.model.promocao :as promocao]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.promocoes :as repo]))

(defn criar!
  "Cadastra a promoção `p` (validada). Devolve o id."
  [db usuario p]
  (let [id (repo/criar! db (:id usuario) p)]
    (aud/registrar! db usuario "promocao.criar" "promocao" id (str (:nome p) " — " (promocao/descrever p)))
    id))

(defn alternar!
  "Ativa ou desativa a promoção `id`. Devolve true se ficou ativa, false se
  ficou inativa, nil se não existe."
  [db usuario id]
  (let [ativa (repo/alternar! db id)]
    (when-not (nil? ativa)
      (aud/registrar! db usuario (if ativa "promocao.ativar" "promocao.desativar") "promocao" id nil))
    ativa))
