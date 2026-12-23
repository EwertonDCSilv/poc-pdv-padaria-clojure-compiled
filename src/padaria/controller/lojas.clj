;; padaria.controller.lojas — cadastro de lojas da rede e dos terminais (caixas
;; físicos) de cada loja. Só administradores.
(ns padaria.controller.lojas
  (:require [padaria.controller.produtos :refer [id-param]]
            [padaria.util.documentos :as documentos]
            [padaria.http.response :as resp]
            [padaria.model.loja :as loja]
            [padaria.repository.lojas :as repo]
            [padaria.services.lojas :as servico]
            [padaria.view.lojas :as view]))

(def mensagens
  {"loja" "Loja cadastrada."
   "terminal" "Terminal cadastrado."
   "desativado" "Terminal desativado."
   "terminal-repetido" "Esta loja já tem um terminal com esse nome."
   "terminal-invalido" "Informe o nome do terminal (até 40 caracteres)."
   "com-caixa" "Feche o caixa do terminal antes de desativá-lo."})

(def ^:private alertas #{"terminal-repetido" "terminal-invalido" "com-caixa"})

(defn- pagina
  [req status extra]
  (let [m (get-in req [:query :msg])
        lojas (mapv #(assoc % :cnpj_formatado (documentos/formatar-cnpj (:cnpj %))) (repo/listar (:db req)))
        dados (merge {:lojas lojas :regioes (repo/regioes (:db req))
                      :fusos (mapv (fn [[v r]] {:valor v :rotulo r}) loja/fusos)
                      :campos {} :erros {} :msg m :mensagem (get mensagens m)
                      :alerta (contains? alertas m)}
                     extra)]
    (resp/pagina req status "lojas" dados #(view/lista (:usuario req) dados))))

(defn index
  "GET /lojas (admin)"
  [req]
  (pagina req 200 {}))

(defn criar
  "POST /lojas (nome, cnpj, cidade, regiao, endereco, fuso, abre, fecha) —
  nome e CNPJ repetidos viram erro de campo."
  [req]
  (let [r (loja/validar-loja (:form req))]
    (if-let [l (:loja r)]
      (if (= :repetida (servico/criar! (:db req) (:usuario req) l))
        (pagina req 422 {:campos (:form req) :erros {:nome "Já existe uma loja com este nome ou CNPJ."}})
        (resp/redirecionar "/lojas?msg=loja"))
      (pagina req 422 {:campos (:form req) :erros (:erros r)}))))

(defn criar-terminal
  "POST /lojas/:id/terminais (nome)"
  [req]
  (let [l (some->> (id-param req) (repo/buscar (:db req)))
        r (loja/validar-terminal (:form req))]
    (cond
      (nil? l) (resp/redirecionar "/lojas")
      (:erros r) (resp/redirecionar "/lojas?msg=terminal-invalido")
      (= :repetido (servico/criar-terminal! (:db req) (:usuario req) l (get-in r [:terminal :nome])))
      (resp/redirecionar "/lojas?msg=terminal-repetido")
      :else (resp/redirecionar "/lojas?msg=terminal"))))

(defn desativar-terminal
  "POST /terminais/:id/desativar — recusa enquanto houver caixa aberto."
  [req]
  (if-let [id (id-param req)]
    (if (servico/desativar-terminal! (:db req) (:usuario req) id)
      (resp/redirecionar "/lojas?msg=desativado")
      (resp/redirecionar "/lojas?msg=com-caixa"))
    (resp/redirecionar "/lojas")))
