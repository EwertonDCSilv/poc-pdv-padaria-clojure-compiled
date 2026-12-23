# Segredos de desenvolvimento

Valores **públicos** usados pelo Compose quando `PADARIA_SEGREDOS` não é
definido: os mesmos padrões de `padaria.infra.config` (`padaria` para o banco e
`padaria123` para o administrador inicial). Servem só para a stack local e o
CI descartável.

Fora do desenvolvimento, crie um diretório fora do repositório com os
arquivos `db_senha` e `admin_senha` (legíveis pelo UID 10001 do container) e
aponte `PADARIA_SEGREDOS` para ele no `.env`. Um volume PostgreSQL já criado
mantém a senha da criação: trocar `db_senha` depois exige `ALTER ROLE`.
