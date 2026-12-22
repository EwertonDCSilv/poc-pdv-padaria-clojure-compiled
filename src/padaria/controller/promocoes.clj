;; padaria.controller.promocoes — cadastro das promoções que o PDV aplica
;; sozinho (leve X pague Y e desconto por horário). Só administradores.
(ns padaria.controller.promocoes
  (:require [padaria.controller.produtos :refer [id-param loja-atual]]
            [padaria.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.model.promocao :as promocao]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.produtos :as produtos]
            [padaria.repository.promocoes :as repo]
            [padaria.view.promocoes :as view]))

(def mensagens
  {"criada" "Promoção criada. O PDV já aplica a regra."
   "ativada" "Promoção ativada."
   "desativada" "Promoção desativada."})

(defn- pagina
  [req status extra]
  (let [db (:db req)
        hoje (formato/hoje)
        hora (formato/hora-local)
        lista (mapv #(assoc % :regra (promocao/descrever %) :vigente_agora (promocao/vigente? % hoje hora))
                    (repo/listar db))
        prods (produtos/listar db (loja-atual req) "")
        m (get-in req [:query :msg])
        dados (merge {:promocoes lista
                      :produtos (mapv #(select-keys % [:id :nome :categoria]) prods)
                      :categorias (vec (distinct (map :categoria prods)))
                      :tipos (mapv (fn [[v r]] {:valor v :rotulo r}) promocao/tipos)
                      :campos {:tipo "leve_pague"} :erros {} :msg m :mensagem (get mensagens m)}
                     extra)]
    (resp/pagina req status "promocoes" dados #(view/lista (:usuario req) dados))))

(defn index
  "GET /promocoes (admin)"
  [req]
  (pagina req 200 {}))

(defn criar
  "POST /promocoes (admin)"
  [req]
  (let [r (promocao/validar (:form req))]
    (if-let [p (:promocao r)]
      (let [id (repo/criar! (:db req) (:id (:usuario req)) p)]
        (aud/registrar! (:db req) (:usuario req) "promocao.criar" "promocao" id
                        (str (:nome p) " — " (promocao/descrever p)))
        (resp/redirecionar "/promocoes?msg=criada"))
      (pagina req 422 {:campos (:form req) :erros (:erros r)}))))

(defn alternar
  "POST /promocoes/:id/alternar (admin) — ativa ou desativa."
  [req]
  (let [id (id-param req)
        ativa (when id (repo/alternar! (:db req) id))]
    (if (nil? ativa)
      (resp/redirecionar "/promocoes")
      (do (aud/registrar! (:db req) (:usuario req) (if ativa "promocao.ativar" "promocao.desativar")
                          "promocao" id nil)
          (resp/redirecionar (str "/promocoes?msg=" (if ativa "ativada" "desativada")))))))
