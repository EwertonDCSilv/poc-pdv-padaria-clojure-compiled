#!/usr/bin/env bash
# Smoke test ponta a ponta contra o PostgreSQL, o Kafka e o Mailpit do
# docker-compose: controle de acesso, login/logout por cookie, papéis, CRUD de
# produtos, administração de usuários, pedido simulado do iFood -> Kafka ->
# worker -> banco, transições de status e DLQ; caixa (PDV) com dinheiro, PIX,
# cancelamentos, sangria e fechamento; promoções e CPF na nota; lojas e
# terminais; /ready, /metrics e o limite de tentativas de login; livro de
# estoque; encomendas; relatórios/CSV; auditoria; e o binário de tarefas
# entregando a outbox (Kafka + e-mail conferido na API do Mailpit).
#
# Uso: scripts/smoke.sh WEB WORKER SIMULADOR TAREFAS
# O web sobe numa porta própria (SMOKE_PORT, padrão 18181) e recebe SIGTERM no
# fim. Não é SIGINT: um job em background de um shell não interativo começa
# com SIGINT ignorado, e um wrapper (scripts/in-container/) não poderia
# capturá-lo.
# O grupo do smoke é próprio; pode coexistir com o worker normal.
# WEB, WORKER, SIMULADOR e TAREFAS podem ser os links de scripts/in-container/
# (`make docker-smoke`), que rodam cada binário num container.
set -euo pipefail

web="${1:?uso: scripts/smoke.sh WEB WORKER SIMULATOR}"
worker="${2:?uso: scripts/smoke.sh WEB WORKER SIMULATOR}"
sim="${3:?uso: scripts/smoke.sh WEB WORKER SIMULATOR JOBS}"
jobs="${4:?uso: scripts/smoke.sh WEB WORKER SIMULATOR JOBS}"
mailpit="${MAILPIT_API:-http://127.0.0.1:8025/api/v1}"
command -v jq >/dev/null || { echo "smoke: precisa do jq"; exit 1; }
port="${SMOKE_PORT:-18181}"
base="http://127.0.0.1:${port}"
admin_email="${ADMIN_EMAIL:-admin@bakery.local}"
if [[ -n "${ADMIN_PASSWORD_FILE:-}" && -z "${ADMIN_PASSWORD:-}" ]]; then
  admin_password="$(tr -d '[:space:]' < "${ADMIN_PASSWORD_FILE}")"
else
  admin_password="${ADMIN_PASSWORD:-padaria123}"
fi
tmp="$(mktemp -d)"
log="${tmp}/web.log"
admin="${tmp}/admin.cookies"
clerk="${tmp}/clerk.cookies"
failures=0
export KAFKA_GROUP="${SMOKE_KAFKA_GROUP:-bakery-smoke-$$}"

PORT="${port}" "${web}" >"${log}" 2>&1 &
web_pid=$!
trap 'kill -TERM "${web_pid}" 2>/dev/null || true; wait "${web_pid}" 2>/dev/null || true; rm -r "${tmp}"' EXIT

for _ in $(seq 1 100); do
  curl -fs "${base}/health" >/dev/null 2>&1 && break
  sleep 0.1
done

# esperar NOME ESPERADO OBTIDO
expect() {
  if [[ "$2" == "$3" ]]; then
    printf 'ok    %s (%s)\n' "$1" "$3"
  else
    printf 'FALHA %s: esperado %s, obtido %s\n' "$1" "$2" "$3"
    failures=$((failures + 1))
  fi
}

# csrf COOKIES -> token anti-CSRF da sessão do jar: SHA-256 de "csrf:" e dos
# bytes do token de sessão (bakery.util.security/csrf). Vazio sem sessão.
csrf() {
  local t
  t="$(awk -F'\t' '$6 == "bakery_session" {print $7}' "$1" 2>/dev/null | tail -1)"
  [[ -n "${t}" ]] && python3 -c 'import hashlib, sys
print(hashlib.sha256(b"csrf:" + bytes.fromhex(sys.argv[1])).hexdigest())' "${t}"
  return 0
}

# req COOKIES MÉTODO CAMINHO [DADOS] [TRACEPARENT] -> código e destino sem a base
req() {
  local jar="$1" method="$2" path="$3" token
  local args=(-s -o /dev/null -w '%{http_code} %{redirect_url}' -b "${jar}" -c "${jar}" -X "${method}")
  token="$(csrf "${jar}")"
  [[ "${method}" == POST && -n "${token}" && -z "${NO_CSRF:-}" ]] && args+=(-H "X-CSRF-Token: ${token}")
  [[ $# -ge 4 ]] && args+=(--data "$4")
  [[ $# -ge 5 ]] && args+=(-H "traceparent: $5")
  curl "${args[@]}" "${base}${path}" | sed "s#${base}##; s/ $//"
}

# codigo COOKIES MÉTODO CAMINHO [DADOS] -> código HTTP
code() { req "$@" | cut -d' ' -f1; }

# pagina COOKIES CAMINHO -> HTML com uma linha de tabela por linha de texto
page() { curl -s -b "$1" "${base}$2" | sed 's#<tr>#\n<tr>#g'; }

login() { # COOKIES EMAIL SENHA -> código HTTP
  : >"$1"
  curl -s -o /dev/null -w '%{http_code}' -c "$1" --data-urlencode "email=$2" \
    --data-urlencode "password=$3" "${base}/login"
}

at_least_one() { [[ "$1" -ge 1 ]] && echo 1 || echo 0; }
# eventos ARQUIVO FILTRO-JQ -> quantas linhas JSON do log passam no filtro
events() { jq -Rn "[inputs | fromjson? | select($2)] | length" "$1"; }

# json COOKIES CAMINHO FILTRO-JQ [DADOS] -> valor extraído da resposta JSON
json() {
  local args=(-s -b "$1" -H 'Accept: application/json')
  [[ $# -ge 4 ]] && args+=(--data "$4" -H "X-CSRF-Token: $(csrf "$1")")
  curl "${args[@]}" "${base}$2" | jq -r "$3"
}

# id_da_venda "303 /register/sales/12?msg=..." -> 12
destination_id() { sed -E 's#.*/([0-9]+)\?.*#\1#' <<<"$1"; }

# valid_cnpj 8+4 DÍGITOS -> CNPJ de 14 dígitos com os verificadores (módulo 11)
valid_cnpj() {
  local d="$1" weights sum i dv
  for weights in "5 4 3 2 9 8 7 6 5 4 3 2" "6 5 4 3 2 9 8 7 6 5 4 3 2"; do
    sum=0; i=0
    for w in ${weights}; do sum=$((sum + ${d:i:1} * w)); i=$((i + 1)); done
    dv=$((sum % 11 < 2 ? 0 : 11 - sum % 11)); d="${d}${dv}"
  done
  echo "${d}"
}

# open_at_terminal COOKIES: se o PDV pedir o terminal, escolhe o primeiro ativo
open_at_terminal() {
  if [[ "$(req "$1" GET /register)" == "303 /register/terminal" ]]; then
    local t; t="$(json "$1" /register/terminal '.data.terminals[0].id')"
    expect "escolher terminal" "303 /register?msg=terminal" "$(req "$1" POST /register/terminal "terminal_id=${t}")"
  fi
}

last_order() { # vazio quando ainda não há pedidos (banco novo)
  page "${admin}" /orders | { grep -oE 'href="/orders/[0-9]+"' || true; } | tr -dc '0-9\n' | sort -n | tail -1
}

echo "== acesso e sessão"
: >"${admin}"
expect "health público" 200 "$(code "${admin}" GET /health)"
trace="1234567890abcdef1234567890abcdef"
trace_response="$(curl -fsS -D - -o /dev/null \
  -H "traceparent: 00-${trace}-1234567890abcdef-01" "${base}/health?q=private_probe" |
  awk 'tolower($1) == "x-trace-id:" {gsub(/\r/, "", $2); print $2}')"
expect "resposta ecoa trace ID W3C" "$trace" "$trace_response"
expect "log JSON correlaciona HTTP sem query string" true \
  "$(jq -Rsr --arg id "$trace" 'split("\n") | map(try fromjson catch empty) |
    any(.event == "http.response" and .trace_id == $id and .path == "/health" and
        .status == 200 and (.duration_us >= 0))' "$log")"
expect "sem sessão vai para o login" "303 /login?next=/products/1" "$(req "${admin}" GET /products/1)"
expect "painel sem sessão vai para o login sem parâmetro" "303 /login" "$(req "${admin}" GET /dashboard)"
expect "página de login" 200 "$(code "${admin}" GET /login)"
expect "login fornece dados para o React" 1 \
  "$(curl -s -H 'Accept: application/json' "${base}/login" | grep -c '"page":"login"')"
expect "senha errada" 401 "$(login "${admin}" "${admin_email}" wrong)"
expect "login do admin" 303 "$(login "${admin}" "${admin_email}" "${admin_password}")"
expect "cookie HttpOnly gravado" 1 "$(grep -c '^#HttpOnly_127.0.0.1.*bakery_session' "${admin}")"
forged="bakery_session=$(printf 'a%.0s' {1..64})"
expect "token forjado é ignorado" 303 \
  "$(curl -s -o /dev/null -w '%{http_code}' -H "Cookie: ${forged}" "${base}/products")"
lockout="lockout-$$@bakery.local"
for _ in 1 2 3 4 5; do login "${tmp}/lockout.cookies" "${lockout}" wrong >/dev/null; done
expect "6ª tentativa do mesmo e-mail é bloqueada" 429 "$(login "${tmp}/lockout.cookies" "${lockout}" wrong)"
token_admin="$(csrf "${admin}")"
expect "CSRF: header da resposta traz o token da sessão" "${token_admin}" \
  "$(curl -s -D - -o /dev/null -b "${admin}" "${base}/dashboard" | tr -d '\r' | awk -F': ' 'tolower($1) == "x-csrf-token" {print $2}')"
expect "CSRF: formulário POST do HTML recebe o campo oculto" 1 \
  "$(at_least_one "$(page "${admin}" /users | grep -c "name=\"_csrf\" value=\"${token_admin}\"")")"
expect "CSRF: POST autenticado sem token é recusado" 403 \
  "$(NO_CSRF=1 code "${admin}" POST /products 'name=CSRF&category=X&price=1&stock=1')"
expect "CSRF: token de outra sessão é recusado" 403 \
  "$(curl -s -o /dev/null -w '%{http_code}' -b "${admin}" -H "X-CSRF-Token: $(printf 'b%.0s' {1..64})" \
     --data 'name=CSRF&category=X&price=1&stock=1' "${base}/products")"
expect "CSRF: campo _csrf do formulário também vale" "303 /products?msg=created" \
  "$(NO_CSRF=1 req "${admin}" POST /products "name=CSRF+$$&category=Doces&price=1&stock=1&_csrf=${token_admin}")"
expect "bloqueio não afeta outro e-mail" 401 "$(login "${tmp}/lockout.cookies" "other-$$@bakery.local" wrong)"

echo "== prontidão e métricas"
expect "ready com banco e esquema" "ready ok true" \
  "$(curl -s "${base}/ready" | jq -r '"\(.status) \(.database) \(.schema == .expected_schema)"')"
metrics="$(curl -s "${base}/metrics")"
expect "metrics: contador por rota, método e status" 1 \
  "$(grep -c '^bakery_http_requests_total{route="/login",method="post",status="429"} 1$' <<<"${metrics}")"
expect "metrics: histograma de duração" 1 "$(grep -c '^bakery_http_duration_seconds_bucket{le="+Inf"} ' <<<"${metrics}")"
expect "metrics: banco disponível" "bakery_database_available 1" "$(grep '^bakery_database_available ' <<<"${metrics}")"
expect "metrics: rota com parâmetro vira padrão" 1 \
  "$(at_least_one "$(grep -c 'route="/products/:id"' <<<"${metrics}")")"

echo "== produtos (admin)"
name_url="Smoke+$$+%3Ci%3Eteste%3C%2Fi%3E"
expect "lista" 200 "$(code "${admin}" GET /products)"
json="$(curl -s -b "${admin}" -H 'Accept: application/json' "${base}/products")"
expect "produtos fornece dados para o React" 1 "$(grep -c '"page":"products"' <<<"${json}")"
expect "JSON não expõe senhas" 0 "$(grep -c 'password_hash\|"password"' <<<"${json}" || true)"
expect "JSON entrega erros dos campos" 1 \
  "$(curl -s -b "${admin}" -H 'Accept: application/json' -H "X-CSRF-Token: $(csrf "${admin}")" \
    --data 'name=&category=X&price=a&stock=-1' "${base}/products" | grep -c '"errors":{')"
expect "criar inválido" 422 "$(code "${admin}" POST /products 'name=&category=X&price=a&stock=-1')"
expect "criar" "303 /products?msg=created" \
  "$(req "${admin}" POST /products "name=${name_url}&category=Doces&price=3%2C25&stock=7")"
html="$(page "${admin}" "/products?q=Smoke+$$")"
id="$(grep -oE '/products/[0-9]+/edit' <<<"${html}" | head -1 | tr -dc '0-9')"
expect "produto criado aparece na busca" 1 "$([[ -n "${id}" ]] && echo 1 || echo 0)"
expect "nome escapado no HTML" 1 "$(grep -c 'Smoke [0-9]* &lt;i&gt;teste&lt;/i&gt;' <<<"${html}")"
expect "atualizar" 303 \
  "$(code "${admin}" POST "/products/${id}" 'name=Smoke+editado&category=Bolos&price=1234&stock=40')"
expect "preço formatado por NumberFormat pt-BR" 1 \
  "$(page "${admin}" "/products/${id}" | grep -c 'R\$.1\.234,00')"

echo "== usuários e papéis"
email="smoke-$$@bakery.local"
expect "criar atendente" "303 /users?msg=created" \
  "$(req "${admin}" POST /users "name=Atendente+$$&email=${email}&password=atende123&role=clerk")"
expect "e-mail duplicado (SQLState 23505)" 422 \
  "$(code "${admin}" POST /users "name=X&email=${email^^}&password=atende123&role=clerk")"
uid="$(page "${admin}" /users | grep "<td>${email}</td>" | grep -oE '/users/[0-9]+/delete' | tr -dc '0-9')"
expect "admin não tem botão de excluir a si mesmo" 1 \
  "$(page "${admin}" /users | grep "<td>${admin_email}</td>" | grep -c 'você')"
expect "login do atendente" 303 "$(login "${clerk}" "${email}" atende123)"
expect "atendente não administra usuários" 403 "$(code "${clerk}" GET /users)"
expect "permissões também protegem os dados JSON" 1 \
  "$(curl -s -b "${clerk}" -H 'Accept: application/json' "${base}/users" | grep -c '"page":"forbidden"')"
expect "atendente não exclui produto" 403 "$(code "${clerk}" POST "/products/${id}/delete")"
expect "atendente edita produto" 200 "$(code "${clerk}" GET "/products/${id}/edit")"
expect "admin exclui produto" 303 "$(code "${admin}" POST "/products/${id}/delete")"
expect "excluído some" 404 "$(code "${admin}" GET "/products/${id}")"

echo "== pedidos do iFood (Kafka)"
before="$(last_order)"
expect "simular publica no Kafka" "303 /orders?msg=simulated" "$(req "${clerk}" POST /orders/simulate)"
"${sim}" 1 --invalid >/dev/null
WORKER_MAX_CYCLES="${SMOKE_WORKER_CYCLES:-6}" "${worker}" >"${tmp}/worker.log" 2>&1
expect "worker processou o pedido (novo ou idempotente)" 1 \
  "$(at_least_one "$(events "${tmp}/worker.log" '.event == "order.written" or .event == "order.duplicate"')")"
expect "malformada foi para a DLQ" 1 "$(at_least_one "$(events "${tmp}/worker.log" '.event == "message.invalid"')")"
expect "worker: toda linha do log é JSON do serviço" 0 \
  "$(jq -Rn '[inputs | select(length > 0) | (fromjson? // {}) | select(.service != "bakery-worker")] | length' "${tmp}/worker.log")"
order="$(last_order)"
expect "pedido novo no painel" 1 "$([[ -n "${order}" && "${order}" != "${before}" ]] && echo 1 || echo 0)"
expect "pedido chega RECEBIDO" 1 "$(page "${clerk}" "/orders/${order}" | grep -c 'class="tag RECEIVED')"
status_url="/orders/${order}/status"
expect "confirmar" "303 /orders/${order}?msg=status" "$(req "${clerk}" POST "${status_url}" 'action=confirm&from=RECEIVED')"
expect "confirmar de novo é conflito" "303 /orders/${order}?msg=conflict" \
  "$(req "${clerk}" POST "${status_url}" 'action=confirm&from=RECEIVED')"
expect "entregar sem despachar é conflito" "303 /orders/${order}?msg=conflict" \
  "$(req "${clerk}" POST "${status_url}" 'action=deliver&from=CONFIRMED')"
expect "cancelar" "303 /orders/${order}?msg=status" "$(req "${clerk}" POST "${status_url}" 'action=cancel&from=CONFIRMED')"
expect "filtro por status" 200 "$(code "${clerk}" GET '/orders?status=CANCELLED')"

echo "== caixa (PDV)"
expect "criar produto do PDV" "303 /products?msg=created" \
  "$(req "${admin}" POST /products "name=PDV+Smoke+$$&category=Doces&price=2%2C50&stock=10&minimum_stock=2")"
product="$(json "${admin}" "/products?q=PDV+Smoke+$$" '.data.products[0].id')"
stock() { json "${admin}" "/products/${product}" '.data.product.stock'; }
expect "estoque inicial entra no livro" "inbound 10" \
  "$(json "${admin}" "/products/${product}" '.data.movements[0] | "\(.kind) \(.quantity)"')"
opened=0
open_at_terminal "${clerk}"
if [[ "$(json "${clerk}" /register '.page')" == "closed-register" ]]; then
  expect "abrir caixa" "303 /register?msg=opened" "$(req "${clerk}" POST /register/open 'cash_float=100%2C00')"
  opened=1
else
  echo "aviso caixa já estava aberto: o fechamento não será testado"
fi
expect "só um caixa aberto" "303 /register?msg=already-open" "$(req "${clerk}" POST /register/open 'cash_float=50')"
trace_sale="abcdef0123456789abcdef0123456789"
r="$(req "${clerk}" POST /register/sales "q_${product}=3&method=cash&received=10" \
  "00-${trace_sale}-1234567890abcdef-01")"
cash="$(destination_id "${r}")"
expect "venda em dinheiro" "303 /register/sales/${cash}?msg=recorded" "${r}"
if [[ -n "${BAKERY_TEMPO_URL:-}" ]]; then
  trace_found=false
  for _ in $(seq 1 30); do
    if curl -fsS --max-time 2 "${BAKERY_TEMPO_URL}/api/traces/${trace_sale}" 2>/dev/null |
      jq -e '[(.batches // .resourceSpans)[]?.scopeSpans[]?.spans[]?] as $spans
             | any($spans[]; .name == "HTTP POST" and
                 (.spanId as $id | any($spans[];
                   .name == "postgresql update" and .parentSpanId == $id)))' >/dev/null; then
      trace_found=true
      break
    fi
    sleep 1
  done
  expect "Tempo recebeu trace da venda com span JDBC filho" true "$trace_found"
fi
expect "total e troco com BigDecimal" "PAID 7.50 2.50" \
  "$(json "${clerk}" "/register/sales/${cash}" '.data.sale | "\(.status) \(.total) \(.change_due)"')"
expect "venda baixa o estoque pelo livro" "7 sale -3" \
  "$(stock) $(json "${admin}" "/products/${product}" '.data.movements[0] | "\(.kind) \(.quantity)"')"
expect "estoque insuficiente" 422 "$(code "${clerk}" POST /register/sales "q_${product}=99&method=debit")"
expect "troco insuficiente" "O valor recebido é menor que o total." \
  "$(json "${clerk}" /register/sales '.data.errors.received' "q_${product}=1&method=cash&received=1")"
r="$(req "${clerk}" POST /register/sales "q_${product}=1&discount=10%25&method=pix")"
pix="$(destination_id "${r}")"
expect "PIX pendente com BR Code e QR" "PENDING 2.25 000201 true" \
  "$(json "${clerk}" "/register/sales/${pix}" '"\(.data.sale.status) \(.data.sale.total) \(.data.pix.copy_paste[0:6]) \(.data.pix.qr.size > 20)"')"
expect "atendente cancela PIX pendente" "303 /register/sales/${pix}?msg=cancelled" \
  "$(req "${clerk}" POST "/register/sales/${pix}/cancel" 'reason=cliente+desistiu')"
expect "atendente não cancela venda paga" 403 "$(code "${clerk}" POST "/register/sales/${cash}/cancel")"
expect "admin cancela venda paga" "303 /register/sales/${cash}?msg=cancelled" \
  "$(req "${admin}" POST "/register/sales/${cash}/cancel" 'reason=smoke')"
expect "cancelar de novo é conflito" "303 /register/sales/${cash}?msg=conflict" \
  "$(req "${admin}" POST "/register/sales/${cash}/cancel")"
expect "cancelamentos devolvem o estoque" 10 "$(stock)"
expect "criar produto da promoção" "303 /products?msg=created" \
  "$(req "${admin}" POST /products "name=Promo+Smoke+$$&category=Doces&price=4%2C00&stock=10")"
promo_product="$(json "${admin}" "/products?q=Promo+Smoke+$$" '.data.products[0].id')"
expect "atendente não gerencia promoções" 403 "$(code "${clerk}" GET /promotions)"
expect "promoção inválida" 422 "$(code "${admin}" POST /promotions "name=X&kind=buy_x_pay_y&product_id=${promo_product}&buy=2&pay=2")"
expect "criar leve 3 pague 2" "303 /promotions?msg=created" \
  "$(req "${admin}" POST /promotions "name=Leve+3+Smoke+$$&kind=buy_x_pay_y&product_id=${promo_product}&buy=3&pay=2")"
promo="$(json "${admin}" /promotions "[.data.promotions[] | select(.name == \"Leve 3 Smoke $$\")][0].id")"
expect "PDV recebe a regra da promoção" "Leve 3, pague 2" \
  "$(json "${clerk}" /register "[.data.promotions[] | select(.id == ${promo})][0].rule")"
expect "CPF inválido na nota" 422 "$(code "${clerk}" POST /register/sales "q_${promo_product}=3&method=debit&cpf=111.111.111-11")"
r="$(req "${clerk}" POST /register/sales "q_${promo_product}=3&method=debit&cpf=529.982.247-25")"
promo_venda="$(destination_id "${r}")"
expect "venda com promoção e CPF" "303 /register/sales/${promo_venda}?msg=recorded" "${r}"
expect "leve 3 pague 2 desconta uma unidade" "12.00 4.00 8.00 ***.982.247-** Leve 3 Smoke $$" \
  "$(json "${clerk}" "/register/sales/${promo_venda}" '.data.sale | "\(.subtotal) \(.promotion_discount) \(.total) \(.receipt_cpf) \(.items[0].promotion)"')"
expect "CPF completo não vai ao JSON" null "$(json "${clerk}" "/register/sales/${promo_venda}" '.data.sale.cpf')"
expect "desativar promoção" "303 /promotions?msg=deactivated" "$(req "${admin}" POST "/promotions/${promo}/toggle")"
r="$(req "${clerk}" POST /register/sales "q_${promo_product}=3&method=debit")"
expect "sem promoção, preço cheio" "12.00 0.00" \
  "$(json "${clerk}" "/register/sales/$(destination_id "${r}")" '.data.sale | "\(.total) \(.promotion_discount)"')"

expect "sangria" "303 /register?msg=withdrawal" "$(req "${clerk}" POST /register/movements 'kind=withdrawal&value=5&reason=smoke')"
expect "sangria sem motivo" "303 /register?msg=invalid-movement" "$(req "${clerk}" POST /register/movements 'kind=withdrawal&value=5')"
if [[ "${opened}" == 1 ]]; then
  register="$(json "${clerk}" /register/closing '.data.register.id')"
  expect "esperado na gaveta" "95.00" "$(json "${clerk}" /register/closing '.data.reconciliation.expected_cash')"
  expect "fechar caixa" "303 /register/${register}?msg=closed" "$(req "${clerk}" POST /register/close 'counted=94%2C50')"
  expect "diferença do fechamento" "-0.50" "$(json "${clerk}" "/register/${register}" '.data.reconciliation.difference')"
fi

echo "== lojas e terminais"
store_name="Loja Smoke $$"
cnpj="$(valid_cnpj "112223330$(printf '%03d' $(($$ % 1000)))")"
expect "atendente não vê lojas" 403 "$(code "${clerk}" GET /stores)"
expect "CNPJ inválido" 422 "$(code "${admin}" POST /stores "name=X+$$&cnpj=11.222.333%2F0001-00")"
expect "horário de fechamento antes da abertura" 422 \
  "$(code "${admin}" POST /stores "name=Y+$$&opens=20%3A00&closes=06%3A00")"
expect "criar loja" "303 /stores?msg=store" \
  "$(req "${admin}" POST /stores "name=Loja+Smoke+$$&cnpj=${cnpj}&city=Campinas&region=Interior+Smoke&address=Rua+A%2C+1&timezone=America%2FSao_Paulo&opens=6%3A00&closes=20%3A00")"
store="$(json "${admin}" /stores "[.data.stores[] | select(.name == \"${store_name}\")][0].id")"
expect "loja com região, endereço e horário" "Interior Smoke|Rua A, 1|06:00|20:00|America/Sao_Paulo" \
  "$(json "${admin}" /stores "[.data.stores[] | select(.id == ${store})][0] | \"\(.region)|\(.address)|\(.opens)|\(.closes)|\(.timezone)\"")"
expect "região nova entra na lista" true \
  "$(json "${admin}" /stores '.data.regions | index("Interior Smoke") != null')"
expect "CNPJ formatado" "${cnpj:0:2}.${cnpj:2:3}.${cnpj:5:3}/${cnpj:8:4}-${cnpj:12:2}" \
  "$(json "${admin}" /stores "[.data.stores[] | select(.id == ${store})][0].cnpj_formatted")"
expect "nome de loja repetido" 422 "$(code "${admin}" POST /stores "name=loja+smoke+$$")"
expect "criar terminal" "303 /stores?msg=terminal" "$(req "${admin}" POST "/stores/${store}/terminals" 'name=Balc%C3%A3o+2')"
expect "terminal repetido" "303 /stores?msg=duplicate-terminal" "$(req "${admin}" POST "/stores/${store}/terminals" 'name=balc%C3%A3o+2')"
term="$(json "${admin}" /stores "[.data.stores[] | select(.id == ${store})][0].terminals[0].id")"
clerk2="${tmp}/clerk2.cookies"
expect "segunda sessão do atendente" 303 "$(login "${clerk2}" "${email}" atende123)"
expect "com vários terminais, o PDV pergunta qual" "303 /register/terminal" "$(req "${clerk2}" GET /register)"
expect "terminal inexistente" "303 /register/terminal?msg=invalid-terminal" "$(req "${clerk2}" POST /register/terminal 'terminal_id=999999999')"
expect "escolher o terminal da loja nova" "303 /register?msg=terminal" "$(req "${clerk2}" POST /register/terminal "terminal_id=${term}")"
expect "o terminal novo começa fechado" closed-register "$(json "${clerk2}" /register '.page')"
expect "abrir caixa no terminal novo" "303 /register?msg=opened" "$(req "${clerk2}" POST /register/open 'cash_float=20')"
expect "loja nova começa sem estoque" "${store_name} 0" \
  "$(json "${clerk2}" "/products/${promo_product}" '"\(.data.store) \(.data.product.stock)"')"
expect "sem estoque na loja nova, a venda é recusada" 422 \
  "$(code "${clerk2}" POST /register/sales "q_${promo_product}=1&method=credit")"
low_at_store() { json "${admin}" /dashboard "[.data.low_stock[] | select(.store_id == ${store})] | length"; }
expect "loja sem movimento não enche a reposição" 0 "$(low_at_store)"
expect "entrada no estoque da loja nova" "303 /products/${promo_product}?msg=moved" \
  "$(req "${clerk2}" POST "/products/${promo_product}/stock" 'kind=inbound&quantity=5&reason=abastecimento')"
promo_hq="$(json "${admin}" "/products/${promo_product}" '.data.product.stock')"
r="$(req "${clerk2}" POST /register/sales "q_${promo_product}=1&method=credit")"
expect "venda é da loja do terminal" "${store_name}" "$(json "${clerk2}" "/register/sales/$(destination_id "${r}")" '.data.sale.store')"
expect "venda baixa só o estoque da loja do terminal" "4 ${promo_hq}" \
  "$(json "${clerk2}" "/products/${promo_product}" '.data.product.stock') $(json "${admin}" "/products/${promo_product}" '.data.product.stock')"
expect "livro da loja nova não mostra a Matriz" "sale inbound" \
  "$(json "${clerk2}" "/products/${promo_product}" '[.data.movements[].kind] | join(" ")')"
expect "painel do admin mostra a reposição da loja nova" 1 "$(low_at_store)"
expect "produto mostra o saldo de cada loja" 4 \
  "$(json "${admin}" "/products/${promo_product}" "[.data.stores[] | select(.store_id == ${store})][0].stock")"
expect "painel mostra a loja" "${store_name} 1 4.00" \
  "$(json "${admin}" /dashboard "[.data.stores[] | select(.store == \"${store_name}\")][0] | \"\(.store) \(.n) \(.total)\"")"
expect "caixas abertos na rede" 1 "$(at_least_one "$(json "${admin}" /dashboard '.data.open_registers')")"
expect "não desativa terminal com caixa aberto" "303 /stores?msg=with-register" "$(req "${admin}" POST "/terminals/${term}/deactivate")"
register2="$(json "${clerk2}" /register/closing '.data.register.id')"
expect "fechar o caixa do terminal novo" "303 /register/${register2}?msg=closed" "$(req "${clerk2}" POST /register/close 'counted=20')"
expect "desativar terminal" "303 /stores?msg=deactivated" "$(req "${admin}" POST "/terminals/${term}/deactivate")"
expect "terminal desativado sai da escolha" 0 \
  "$(json "${clerk2}" /register/terminal "[.data.terminals[] | select(.id == ${term})] | length")"

echo "== livro de estoque"
expect "lançar perda" "303 /products/${product}?msg=moved" \
  "$(req "${clerk}" POST "/products/${product}/stock" 'kind=loss&quantity=2&reason=queimou')"
expect "perda sem estoque suficiente" 422 \
  "$(code "${clerk}" POST "/products/${product}/stock" 'kind=loss&quantity=50&reason=x')"
expect "edição vira ajuste no livro" "adjustment 4" \
  "$(req "${admin}" POST "/products/${product}" 'name=PDV+Smoke&category=Doces&price=2%2C50&stock=12&minimum_stock=2' >/dev/null
     json "${admin}" "/products/${product}" '.data.movements[0] | "\(.kind) \(.quantity)"')"

echo "== encomendas"
customer_email="smoke-$$@customer.local"
pickup_day="$(TZ=America/Sao_Paulo date -d '+2 hour' +%F)"
pickup_hour="$(TZ=America/Sao_Paulo date -d '+2 hour' +%H:%M)"
expect "encomenda inválida" 422 "$(code "${clerk}" POST /preorders 'customer=&value=0')"
r="$(req "${clerk}" POST /preorders "customer=Cliente+$$&phone=11999990000&email=${customer_email}&description=Bolo+smoke&value=120%2C00&deposit=40&date=${pickup_day}&hour=${pickup_hour}")"
preorder="$(destination_id "${r}")"
expect "criar encomenda" "303 /preorders/${preorder}?msg=created" "${r}"
expect "saldo da encomenda" "80.00" "$(json "${clerk}" "/preorders/${preorder}" '.data.preorder.balance')"
expect "encomenda na agenda" 1 \
  "$(json "${clerk}" /preorders "[.data.agenda[].preorders[] | select(.id == ${preorder})] | length")"
expect "marcar pronta" "303 /preorders/${preorder}?msg=status" "$(req "${clerk}" POST "/preorders/${preorder}/status" 'action=ready&from=SCHEDULED')"
expect "transição proibida" "303 /preorders/${preorder}?msg=conflict" "$(req "${clerk}" POST "/preorders/${preorder}/status" 'action=produce&from=READY')"

echo "== painel, relatórios, auditoria e conta"
expect "painel" dashboard "$(json "${clerk}" /dashboard '.page')"
expect "atendente não vê relatórios" 403 "$(code "${clerk}" GET /reports)"
expect "relatório do período" reports "$(json "${admin}" /reports '.page')"
csv_headers="$(curl -s -D - -o /dev/null -b "${admin}" "${base}/reports/sales.csv")"
expect "CSV para download" 1 "$(grep -ci '^content-disposition: attachment; filename="sales-' <<<"${csv_headers}")"
expect "CSV com cabeçalho pt-BR" "venda;data;operador;forma;status;subtotal;desconto;total;itens" \
  "$(curl -s -b "${admin}" "${base}/reports/sales.csv" | head -1 | tr -d '\r')"
expect "auditoria registra o cancelamento" 1 \
  "$(json "${admin}" '/audit?action=sale' "[.data.records[] | select(.action == \"sale.cancel\" and .entity_id == ${cash})] | length")"
expect "atendente não vê auditoria" 403 "$(code "${clerk}" GET /audit)"
expect "troca de senha confere a atual" 422 "$(code "${clerk}" POST /account/password 'current=wrong&new=12345678&confirmation=12345678')"

echo "== tarefas (outbox -> Kafka + e-mail)"
JOBS_MAX_CYCLES="${SMOKE_JOBS_CYCLES:-3}" JOBS_INTERVAL_S=1 DAILY_JOBS=false "${jobs}" >"${tmp}/jobs.log" 2>&1
expect "lembrete da véspera enfileirado" 1 \
  "$(events "${tmp}/jobs.log" ".event == \"reminder.enqueued\" and .preorder_id == ${preorder}")"
expect "tarefas: toda linha do log é JSON do serviço" 0 \
  "$(jq -Rn '[inputs | select(length > 0) | (fromjson? // {}) | select(.service != "bakery-jobs")] | length' "${tmp}/jobs.log")"
expect "relay continua o trace da venda no log" 1 \
  "$(at_least_one "$(events "${tmp}/jobs.log" ".event == \"outbox.delivered\" and .trace_id == \"${trace_sale}\"")")"
if [[ -n "${BAKERY_TEMPO_URL:-}" ]]; then
  relay_found=false
  for _ in $(seq 1 30); do
    if curl -fsS --max-time 2 "${BAKERY_TEMPO_URL}/api/traces/${trace_sale}" 2>/dev/null |
      jq -e '[(.batches // .resourceSpans)[]?
               | ((.resource.attributes[]? | select(.key == "service.name") | .value.stringValue) // "") as $svc
               | .scopeSpans[]?.spans[]? | . + {service: $svc}] as $spans
             | any($spans[]; .service == "bakery-jobs" and .name == "outbox kafka bakery.sales" and
                 (.parentSpanId as $parent | any($spans[]; .service == "bakery-web" and .name == "HTTP POST" and .spanId == $parent)))' >/dev/null; then
      relay_found=true
      break
    fi
    sleep 1
  done
  expect "Tempo: relay da outbox no mesmo trace, filho do POST da venda" true "$relay_found"
fi
expect "outbox entregue" 0 "$(json "${admin}" /dashboard '.data.outbox.pending')"
emails="$(curl -s "${mailpit}/search?query=to:${customer_email}" | jq -r '[.messages[].Subject] | sort | join("|")')"
expect "e-mails ao cliente no Mailpit" \
  "Encomenda #${preorder} confirmada|Lembrete: retirada da encomenda #${preorder}|Sua encomenda #${preorder} está pronta" "${emails}"
expect "excluir produto do PDV" 303 "$(code "${admin}" POST "/products/${product}/delete")"
expect "excluir produto da promoção" 303 "$(code "${admin}" POST "/products/${promo_product}/delete")"

echo "== limpeza e logout"
expect "excluir atendente" "303 /users?msg=deleted" "$(req "${admin}" POST "/users/${uid}/delete")"
expect "sessão do excluído deixa de valer" 303 "$(code "${clerk}" GET /products)"
expect "logout" "303 /login" "$(req "${admin}" POST /logout)"
expect "sessão encerrada" 303 "$(code "${admin}" GET /products)"
expect "rota inexistente" 404 "$(code "${admin}" GET /nothing)"

if [[ "${failures}" -ne 0 ]]; then
  echo "--- log do servidor ---"; cat "${log}"
  echo "--- log do worker ---"; cat "${tmp}/worker.log" 2>/dev/null || true
  echo "--- log das tarefas ---"; cat "${tmp}/jobs.log" 2>/dev/null || true
  exit 1
fi
echo "smoke: todas as verificações passaram"
