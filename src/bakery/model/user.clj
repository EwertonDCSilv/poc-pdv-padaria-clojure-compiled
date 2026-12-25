;; bakery.model.user — regras de usuários, papéis e autorização (puro).
(ns bakery.model.user
  (:require [clojure.string :as str]))

(def roles
  "Papéis do painel: admin gerencia usuários e exclui produtos; atendente
  opera produtos e pedidos."
  ["clerk" "admin"])

(def role-labels
  "Rótulo pt-BR de cada papel."
  {"clerk" "atendente" "admin" "admin"})

(defn role-options
  "[valor rótulo] de cada papel, na ordem de `roles`."
  []
  (mapv (fn [r] [r (get role-labels r r)]) roles))

(def ^:private min-password 8)

(defn- text [form k] (str/trim (str (get form k ""))))

(defn- errors
  [{:keys [name email password role]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:name (when (str/blank? name) "Informe o nome.")]
           [:email (when-not (re-matches #"[^@\s]+@[^@\s]+\.[^@\s]+" email) "E-mail inválido.")]
           [:password (when (< (count password) min-password)
                     (str "A senha precisa de pelo menos " min-password " caracteres."))]
           [:role (when-not (some #(= role %) roles) "Escolha um papel válido.")]]))

(defn validate
  "Valida o formulário de novo usuário. Devolve {:user u} com o e-mail em
  minúsculas, ou {:errors e :fields c} (sem a senha) para reexibir."
  [form]
  (let [c {:name (text form :name)
           :email (str/lower-case (text form :email))
           :password (str (get form :password ""))
           :role (text form :role)}
        e (errors c)]
    (if (empty? e)
      {:user c}
      {:errors e :fields (dissoc c :password)})))

(def ^:private level {:public 0 :logged 1 :admin 2})

(defn authorize
  "Decide o acesso a uma rota com exigência `access` (:public, :logged ou
  :admin) para `user` (mapa com :role, ou nil). Devolve :allowed,
  :login (precisa autenticar) ou :forbidden."
  [access user]
  (let [required (get level access 2)
        has (cond (nil? user) 0
                  (= "admin" (:role user)) 2
                  :else 1)]
    (cond
      (>= has required) :allowed
      (nil? user) :login
      :else :forbidden)))

(defn admin? [user] (= "admin" (:role user)))
