;; bakery.model.user-test — testes unitários de bakery.model.user.
(ns bakery.model.user-test
  (:require [bakery.model.user :as user]
            [bakery.test-support :refer [check]]))

(defn- test-validation []
  (check "usuário válido tem e-mail normalizado"
             {:user {:name "Maria" :email "maria@bakery.local" :password "segredo123" :role "clerk"}}
             (user/validate {:name " Maria " :email " Maria@Bakery.LOCAL "
                               :password "segredo123" :role "clerk"}))
  (let [r (user/validate {:name "" :email "x" :password "short" :role "root"})]
    (check "um erro por campo inválido" #{:name :email :password :role} (into #{} (keys (:errors r))))
    (check "senha não volta para o formulário" false (contains? (:fields r) :password))))

(defn- test-authorization []
  (let [admin {:role "admin"}
        clerk {:role "clerk"}]
    (check "rota pública dispensa login" :allowed (user/authorize :public nil))
    (check "rota logada pede login" :login (user/authorize :logged nil))
    (check "atendente acessa rota logada" :allowed (user/authorize :logged clerk))
    (check "atendente é proibido em rota admin" :forbidden (user/authorize :admin clerk))
    (check "admin acessa rota admin" :allowed (user/authorize :admin admin))
    (check "acesso desconhecido exige admin" :forbidden (user/authorize :other clerk))
    (check "rota admin sem sessão pede login" :login (user/authorize :admin nil))))

(defn run-tests
  "Executa os testes de bakery.model.user."
  []
  (test-validation)
  (test-authorization))
