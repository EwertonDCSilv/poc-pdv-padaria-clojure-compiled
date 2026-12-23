;; padaria.model.usuario-test — testes unitários de padaria.model.usuario.
(ns padaria.model.usuario-test
  (:require [padaria.model.usuario :as usuario]
            [padaria.teste :refer [verificar]]))

(defn- testar-validacao []
  (verificar "usuário válido tem e-mail normalizado"
             {:usuario {:nome "Maria" :email "maria@padaria.local" :senha "segredo123" :papel "atendente"}}
             (usuario/validar {:nome " Maria " :email " Maria@Padaria.LOCAL "
                               :senha "segredo123" :papel "atendente"}))
  (let [r (usuario/validar {:nome "" :email "x" :senha "curta" :papel "root"})]
    (verificar "um erro por campo inválido" #{:nome :email :senha :papel} (into #{} (keys (:erros r))))
    (verificar "senha não volta para o formulário" false (contains? (:campos r) :senha))))

(defn- testar-autorizacao []
  (let [admin {:papel "admin"}
        atendente {:papel "atendente"}]
    (verificar "rota pública dispensa login" :permitido (usuario/autorizar :publico nil))
    (verificar "rota logada pede login" :login (usuario/autorizar :logado nil))
    (verificar "atendente acessa rota logada" :permitido (usuario/autorizar :logado atendente))
    (verificar "atendente é proibido em rota admin" :proibido (usuario/autorizar :admin atendente))
    (verificar "admin acessa rota admin" :permitido (usuario/autorizar :admin admin))
    (verificar "acesso desconhecido exige admin" :proibido (usuario/autorizar :outro atendente))
    (verificar "rota admin sem sessão pede login" :login (usuario/autorizar :admin nil))))

(defn testar
  "Executa os testes de padaria.model.usuario."
  []
  (testar-validacao)
  (testar-autorizacao))
