# Segredos de desenvolvimento

Valores **públicos** usados pelo Compose quando `BAKERY_SECRETS` não é
definido: os mesmos padrões de `bakery.infra.config` (`bakery` para o banco e
`padaria123` para o administrador inicial). Servem só para a stack local e o
CI descartável.

Fora do desenvolvimento, crie um diretório fora do repositório com os
arquivos `db_password` e `admin_password` (legíveis pelo UID 10001 do container) e
aponte `BAKERY_SECRETS` para ele no `.env`. Um volume PostgreSQL já criado
mantém a senha da criação: trocar `db_password` depois exige `ALTER ROLE`.
