#!/usr/bin/env bash
# Smoke test ponta a ponta contra o PostgreSQL e o Kafka do docker-compose:
# controle de acesso, login/logout por cookie, papéis, CRUD de produtos,
# administração de usuários, pedido simulado do iFood -> Kafka -> worker ->
# banco, transições de status (com evento no Kafka) e DLQ.
#
# Uso: scripts/smoke.sh WEB WORKER SIMULADOR
# O web sobe numa porta própria (SMOKE_PORT, padrão 18181) e recebe SIGINT no fim.
# Não rode junto com um `make worker`: os dois entram no mesmo consumer group.
set -euo pipefail

web="${1:?uso: scripts/smoke.sh WEB WORKER SIMULADOR}"
worker="${2:?uso: scripts/smoke.sh WEB WORKER SIMULADOR}"
sim="${3:?uso: scripts/smoke.sh WEB WORKER SIMULADOR}"
port="${SMOKE_PORT:-18181}"
base="http://127.0.0.1:${port}"
admin_email="${ADMIN_EMAIL:-admin@padaria.local}"
admin_senha="${ADMIN_SENHA:-padaria123}"
tmp="$(mktemp -d)"
log="${tmp}/web.log"
adm="${tmp}/admin.cookies"
atd="${tmp}/atendente.cookies"
falhas=0

PORT="${port}" "${web}" >"${log}" 2>&1 &
pid=$!
trap 'kill -INT "${pid}" 2>/dev/null || true; wait "${pid}" 2>/dev/null || true; rm -r "${tmp}"' EXIT

for _ in $(seq 1 100); do
  curl -fs "${base}/health" >/dev/null 2>&1 && break
  sleep 0.1
done

# esperar NOME ESPERADO OBTIDO
esperar() {
  if [[ "$2" == "$3" ]]; then
    printf 'ok    %s (%s)\n' "$1" "$3"
  else
    printf 'FALHA %s: esperado %s, obtido %s\n' "$1" "$2" "$3"
    falhas=$((falhas + 1))
  fi
}

# req COOKIES MÉTODO CAMINHO [DADOS] -> "código destino" (destino sem a base)
req() {
  local jar="$1" metodo="$2" caminho="$3"
  local args=(-s -o /dev/null -w '%{http_code} %{redirect_url}' -b "${jar}" -c "${jar}" -X "${metodo}")
  [[ $# -ge 4 ]] && args+=(--data "$4")
  curl "${args[@]}" "${base}${caminho}" | sed "s#${base}##; s/ $//"
}

# codigo COOKIES MÉTODO CAMINHO [DADOS] -> código HTTP
codigo() { req "$@" | cut -d' ' -f1; }

# pagina COOKIES CAMINHO -> HTML com uma linha de tabela por linha de texto
pagina() { curl -s -b "$1" "${base}$2" | sed 's#<tr>#\n<tr>#g'; }

login() { # COOKIES EMAIL SENHA -> código HTTP
  : >"$1"
  curl -s -o /dev/null -w '%{http_code}' -c "$1" --data-urlencode "email=$2" \
    --data-urlencode "senha=$3" "${base}/login"
}

pelo_menos_um() { [[ "$1" -ge 1 ]] && echo 1 || echo 0; }

ultimo_pedido() {
  pagina "${adm}" /pedidos | grep -oE 'href="/pedidos/[0-9]+"' | tr -dc '0-9\n' | sort -n | tail -1
}

echo "== acesso e sessão"
: >"${adm}"
esperar "health público" 200 "$(codigo "${adm}" GET /health)"
esperar "sem sessão vai para o login" "303 /login?proximo=%2Fprodutos%2F1" "$(req "${adm}" GET /produtos/1)"
esperar "página de login" 200 "$(codigo "${adm}" GET /login)"
esperar "login fornece dados para o React" 1 \
  "$(curl -s -H 'Accept: application/json' "${base}/login" | grep -c '"pagina":"login"')"
esperar "senha errada" 401 "$(login "${adm}" "${admin_email}" errada)"
esperar "login do admin" 303 "$(login "${adm}" "${admin_email}" "${admin_senha}")"
esperar "cookie HttpOnly gravado" 1 "$(grep -c '^#HttpOnly_127.0.0.1.*padaria_sessao' "${adm}")"
forjado="padaria_sessao=$(printf 'a%.0s' {1..64})"
esperar "token forjado é ignorado" 303 \
  "$(curl -s -o /dev/null -w '%{http_code}' -H "Cookie: ${forjado}" "${base}/produtos")"

echo "== produtos (admin)"
nome_url="Smoke+$$+%3Ci%3Eteste%3C%2Fi%3E"
esperar "lista" 200 "$(codigo "${adm}" GET /produtos)"
json="$(curl -s -b "${adm}" -H 'Accept: application/json' "${base}/produtos")"
esperar "produtos fornece dados para o React" 1 "$(grep -c '"pagina":"produtos"' <<<"${json}")"
esperar "JSON não expõe senhas" 0 "$(grep -c 'senha_hash\|"senha"' <<<"${json}" || true)"
esperar "JSON entrega erros dos campos" 1 \
  "$(curl -s -b "${adm}" -H 'Accept: application/json' --data 'nome=&categoria=X&preco=a&estoque=-1' "${base}/produtos" | grep -c '"erros":{')"
esperar "criar inválido" 422 "$(codigo "${adm}" POST /produtos 'nome=&categoria=X&preco=a&estoque=-1')"
esperar "criar" "303 /produtos?msg=criado" \
  "$(req "${adm}" POST /produtos "nome=${nome_url}&categoria=Doces&preco=3%2C25&estoque=7")"
html="$(pagina "${adm}" "/produtos?q=Smoke+$$")"
id="$(grep -oE '/produtos/[0-9]+/editar' <<<"${html}" | head -1 | tr -dc '0-9')"
esperar "produto criado aparece na busca" 1 "$([[ -n "${id}" ]] && echo 1 || echo 0)"
esperar "nome escapado no HTML" 1 "$(grep -c 'Smoke [0-9]* &lt;i&gt;teste&lt;/i&gt;' <<<"${html}")"
esperar "atualizar" 303 \
  "$(codigo "${adm}" POST "/produtos/${id}" 'nome=Smoke+editado&categoria=Bolos&preco=1234&estoque=40')"
esperar "preço formatado por NumberFormat pt-BR" 1 \
  "$(pagina "${adm}" "/produtos/${id}" | grep -c 'R\$.1\.234,00')"

echo "== usuários e papéis"
email="smoke-$$@padaria.local"
esperar "criar atendente" "303 /usuarios?msg=criado" \
  "$(req "${adm}" POST /usuarios "nome=Atendente+$$&email=${email}&senha=atende123&papel=atendente")"
esperar "e-mail duplicado (SQLState 23505)" 422 \
  "$(codigo "${adm}" POST /usuarios "nome=X&email=${email^^}&senha=atende123&papel=atendente")"
uid="$(pagina "${adm}" /usuarios | grep "<td>${email}</td>" | grep -oE '/usuarios/[0-9]+/excluir' | tr -dc '0-9')"
esperar "admin não tem botão de excluir a si mesmo" 1 \
  "$(pagina "${adm}" /usuarios | grep "<td>${admin_email}</td>" | grep -c 'você')"
esperar "login do atendente" 303 "$(login "${atd}" "${email}" atende123)"
esperar "atendente não administra usuários" 403 "$(codigo "${atd}" GET /usuarios)"
esperar "permissões também protegem os dados JSON" 1 \
  "$(curl -s -b "${atd}" -H 'Accept: application/json' "${base}/usuarios" | grep -c '"pagina":"proibido"')"
esperar "atendente não exclui produto" 403 "$(codigo "${atd}" POST "/produtos/${id}/excluir")"
esperar "atendente edita produto" 200 "$(codigo "${atd}" GET "/produtos/${id}/editar")"
esperar "admin exclui produto" 303 "$(codigo "${adm}" POST "/produtos/${id}/excluir")"
esperar "excluído some" 404 "$(codigo "${adm}" GET "/produtos/${id}")"

echo "== pedidos do iFood (Kafka)"
antes="$(ultimo_pedido)"
esperar "simular publica no Kafka" "303 /pedidos?msg=simulado" "$(req "${atd}" POST /pedidos/simular)"
"${sim}" 1 --invalido >/dev/null
WORKER_MAX_CICLOS="${SMOKE_WORKER_CICLOS:-6}" "${worker}" >"${tmp}/worker.log" 2>&1
esperar "worker gravou o pedido" 1 "$(pelo_menos_um "$(grep -c 'gravado id' "${tmp}/worker.log")")"
esperar "malformada foi para a DLQ" 1 "$(pelo_menos_um "$(grep -c 'mensagem inválida' "${tmp}/worker.log")")"
pedido="$(ultimo_pedido)"
esperar "pedido novo no painel" 1 "$([[ -n "${pedido}" && "${pedido}" != "${antes}" ]] && echo 1 || echo 0)"
esperar "pedido chega RECEBIDO" 1 "$(pagina "${atd}" "/pedidos/${pedido}" | grep -c 'class="tag RECEBIDO')"
status_url="/pedidos/${pedido}/status"
esperar "confirmar" "303 /pedidos/${pedido}?msg=status" "$(req "${atd}" POST "${status_url}" 'acao=confirmar&de=RECEBIDO')"
esperar "confirmar de novo é conflito" "303 /pedidos/${pedido}?msg=conflito" \
  "$(req "${atd}" POST "${status_url}" 'acao=confirmar&de=RECEBIDO')"
esperar "entregar sem despachar é conflito" "303 /pedidos/${pedido}?msg=conflito" \
  "$(req "${atd}" POST "${status_url}" 'acao=entregar&de=CONFIRMADO')"
esperar "cancelar" "303 /pedidos/${pedido}?msg=status" "$(req "${atd}" POST "${status_url}" 'acao=cancelar&de=CONFIRMADO')"
esperar "filtro por status" 200 "$(codigo "${atd}" GET '/pedidos?status=CANCELADO')"

echo "== limpeza e logout"
esperar "excluir atendente" "303 /usuarios?msg=excluido" "$(req "${adm}" POST "/usuarios/${uid}/excluir")"
esperar "sessão do excluído deixa de valer" 303 "$(codigo "${atd}" GET /produtos)"
esperar "logout" "303 /login" "$(req "${adm}" POST /logout)"
esperar "sessão encerrada" 303 "$(codigo "${adm}" GET /produtos)"
esperar "rota inexistente" 404 "$(codigo "${adm}" GET /nada)"

if [[ "${falhas}" -ne 0 ]]; then
  echo "--- log do servidor ---"; cat "${log}"
  echo "--- log do worker ---"; cat "${tmp}/worker.log" 2>/dev/null || true
  exit 1
fi
echo "smoke: todas as verificações passaram"
