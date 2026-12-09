;; padaria.model.usuario — regras de usuários, papéis e autorização (puro).
(ns padaria.model.usuario
  (:require [clojure.string :as str]))

(def papeis
  "Papéis do painel: admin gerencia usuários e exclui produtos; atendente
  opera produtos e pedidos."
  ["atendente" "admin"])

(def ^:private min-senha 8)

(defn- texto [form k] (str/trim (str (get form k ""))))

(defn- erros
  [{:keys [nome email senha papel]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:nome (when (str/blank? nome) "Informe o nome.")]
           [:email (when-not (re-matches #"[^@\s]+@[^@\s]+\.[^@\s]+" email) "E-mail inválido.")]
           [:senha (when (< (count senha) min-senha)
                     (str "A senha precisa de pelo menos " min-senha " caracteres."))]
           [:papel (when-not (some #(= papel %) papeis) "Escolha um papel válido.")]]))

(defn validar
  "Valida o formulário de novo usuário. Devolve {:usuario u} com o e-mail em
  minúsculas, ou {:erros e :campos c} (sem a senha) para reexibir."
  [form]
  (let [c {:nome (texto form :nome)
           :email (str/lower-case (texto form :email))
           :senha (str (get form :senha ""))
           :papel (texto form :papel)}
        e (erros c)]
    (if (empty? e)
      {:usuario c}
      {:erros e :campos (dissoc c :senha)})))

(def ^:private nivel {:publico 0 :logado 1 :admin 2})

(defn autorizar
  "Decide o acesso a uma rota com exigência `acesso` (:publico, :logado ou
  :admin) para `usuario` (mapa com :papel, ou nil). Devolve :permitido,
  :login (precisa autenticar) ou :proibido."
  [acesso usuario]
  (let [exigido (get nivel acesso 2)
        tem (cond (nil? usuario) 0
                  (= "admin" (:papel usuario)) 2
                  :else 1)]
    (cond
      (>= tem exigido) :permitido
      (nil? usuario) :login
      :else :proibido)))

(defn admin? [usuario] (= "admin" (:papel usuario)))
