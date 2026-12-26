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
# Fala só a API JSON (/api): corpo JSON, status HTTP e o token anti-CSRF no
# header X-CSRF-Token; nenhuma tela passa pelo servidor.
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

# call COOKIES MÉTODO CAMINHO [JSON] [TRACEPARENT] -> código HTTP; o corpo da
# resposta fica em ${body} (use `last FILTRO-JQ`). CAMINHO é relativo a /api.
body="${tmp}/body.json"
call() {
  local jar="$1" method="$2" path="$3" token
  local args=(-s -o "${body}" -w '%{http_code}' -b "${jar}" -c "${jar}" -X "${method}" -H 'Accept: application/json')
  token="$(csrf "${jar}")"
  [[ "${method}" != GET && -n "${token}" && -z "${NO_CSRF:-}" ]] && args+=(-H "X-CSRF-Token: ${token}")
  [[ $# -ge 4 ]] && args+=(-H 'Content-Type: application/json' --data "$4")
  [[ $# -ge 5 ]] && args+=(-H "traceparent: $5")
  curl "${args[@]}" "${base}/api${path}"
}

# last FILTRO-JQ -> valor extraído do corpo da última chamada
last() { jq -r "$1" "${body}" 2>/dev/null; }

# status_of COOKIES MÉTODO CAMINHO [JSON] -> "código erro" (ex.: "409 conflict")
status_of() { local c; c="$(call "$@")"; echo "${c} $(last '.error // empty')" | sed 's/ $//'; }

# json COOKIES CAMINHO FILTRO-JQ -> valor extraído de um GET
json() { call "$1" GET "$2" >/dev/null; last "$3"; }

# login COOKIES EMAIL SENHA -> código HTTP (o jar recebe o cookie)
login() {
  : >"$1"
  call "$1" POST /session "$(jq -nc --arg e "$2" --arg p "$3" '{email: $e, password: $p}')"
}

at_least_one() { [[ "$1" -ge 1 ]] && echo 1 || echo 0; }
# eventos ARQUIVO FILTRO-JQ -> quantas linhas JSON do log passam no filtro
events() { jq -Rn "[inputs | fromjson? | select($2)] | length" "$1"; }

# sale COOKIES PRODUTO QTD [CAMPOS-JSON] -> código HTTP de POST /register/sales
sale() {
  local extra="${4:-}"
  [[ -n "${extra}" ]] || extra='{}'
  call "$1" POST /register/sales "$(jq -nc --arg p "$2" --arg q "$3" --argjson extra "${extra}" \
    '{items: [{product_id: $p, quantity: $q}]} + $extra')"
}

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
  if [[ "$(status_of "$1" GET /register)" == "409 terminal-required" ]]; then
    local t; t="$(json "$1" /terminals '.terminals[0].id')"
    expect "escolher terminal" 200 "$(call "$1" PUT /session/terminal "{\"terminal_id\": ${t}}")"
  fi
}

last_order() { # vazio quando ainda não há pedidos (banco novo)
  json "${admin}" /orders '[.orders[].id] | max // empty'
}

echo "== acesso e sessão"
: >"${admin}"
expect "health público" 200 "$(curl -s -o /dev/null -w '%{http_code}' "${base}/health")"
trace="1234567890abcdef1234567890abcdef"
trace_response="$(curl -fsS -D - -o /dev/null \
  -H "traceparent: 00-${trace}-1234567890abcdef-01" "${base}/health?q=private_probe" |
  awk 'tolower($1) == "x-trace-id:" {gsub(/\r/, "", $2); print $2}')"
expect "resposta ecoa trace ID W3C" "$trace" "$trace_response"
expect "log JSON correlaciona HTTP sem query string" true \
  "$(jq -Rsr --arg id "$trace" 'split("\n") | map(try fromjson catch empty) |
    any(.event == "http.response" and .trace_id == $id and .path == "/health" and
        .status == 200 and (.duration_us >= 0))' "$log")"
expect "sem sessão a API responde 401, sem redirect" "401 unauthenticated" "$(status_of "${admin}" GET /products/1)"
expect "sem sessão não há usuário" "401 unauthenticated" "$(status_of "${admin}" GET /session)"
expect "o servidor não serve telas fora de /api" "404 not-found" \
  "$(curl -s -o "${body}" -w '%{http_code}' "${base}/products/1") $(last .error)"
expect "nem a raiz" 404 "$(curl -s -o /dev/null -w '%{http_code}' "${base}/")"
expect "senha errada" 401 "$(login "${admin}" "${admin_email}" wrong)"
expect "erro de login explica" invalid-credentials "$(last .error)"
expect "login do admin" 200 "$(login "${admin}" "${admin_email}" "${admin_password}")"
admin_id="$(last .user.id)"
expect "login devolve o usuário" "${admin_email} admin" "$(last '"\(.user.email) \(.user.role)"')"
expect "cookie HttpOnly gravado" 1 "$(grep -c '^#HttpOnly_127.0.0.1.*bakery_session' "${admin}")"
token_admin="$(csrf "${admin}")"
expect "login devolve o token anti-CSRF da sessão" "${token_admin}" "$(last .csrf_token)"
expect "GET /api/session confirma a sessão" "${admin_email}" "$(json "${admin}" /session .user.email)"
forged="bakery_session=$(printf 'a%.0s' {1..64})"
expect "token forjado é ignorado" 401 \
  "$(curl -s -o /dev/null -w '%{http_code}' -H "Cookie: ${forged}" "${base}/api/products")"
lockout="lockout-$$@bakery.local"
for _ in 1 2 3 4 5; do login "${tmp}/lockout.cookies" "${lockout}" wrong >/dev/null; done
expect "6ª tentativa do mesmo e-mail é bloqueada" 429 "$(login "${tmp}/lockout.cookies" "${lockout}" wrong)"
expect "CSRF: header da resposta traz o token da sessão" "${token_admin}" \
  "$(curl -s -D - -o /dev/null -b "${admin}" "${base}/api/dashboard" | tr -d '\r' | awk -F': ' 'tolower($1) == "x-csrf-token" {print $2}')"
product_json='{"name":"CSRF","category":"Doces","price":"1","stock":"1"}'
expect "CSRF: escrita autenticada sem token é recusada" "403 csrf" \
  "$(NO_CSRF=1 status_of "${admin}" POST /products "${product_json}")"
expect "CSRF: token de outra sessão é recusado" 403 \
  "$(curl -s -o /dev/null -w '%{http_code}' -b "${admin}" -H "X-CSRF-Token: $(printf 'b%.0s' {1..64})" \
     -H 'Content-Type: application/json' --data "${product_json}" "${base}/api/products")"
expect "CSRF: token no corpo não vale, só no header" 403 \
  "$(NO_CSRF=1 call "${admin}" POST /products "{\"name\":\"CSRF\",\"_csrf\":\"${token_admin}\"}")"
expect "CSRF: DELETE também exige o token" 403 "$(NO_CSRF=1 call "${admin}" DELETE /users/999999)"
expect "JSON malformado" "400 invalid-json" "$(status_of "${admin}" POST /products '{"name":')"
expect "bloqueio não afeta outro e-mail" 401 "$(login "${tmp}/lockout.cookies" "other-$$@bakery.local" wrong)"

echo "== prontidão e métricas"
expect "ready com banco e esquema" "ready ok true" \
  "$(curl -s "${base}/ready" | jq -r '"\(.status) \(.database) \(.schema == .expected_schema)"')"
metrics="$(curl -s "${base}/metrics")"
expect "metrics: contador por rota, método e status" 1 \
  "$(grep -c '^bakery_http_requests_total{route="/session",method="post",status="429"} 1$' <<<"${metrics}")"
expect "metrics: histograma de duração" 1 "$(grep -c '^bakery_http_duration_seconds_bucket{le="+Inf"} ' <<<"${metrics}")"
expect "metrics: banco disponível" "bakery_database_available 1" "$(grep '^bakery_database_available ' <<<"${metrics}")"
expect "metrics: rota com parâmetro vira padrão" 1 \
  "$(at_least_one "$(grep -c 'route="/products/:id"' <<<"${metrics}")")"

echo "== produtos (admin)"
expect "lista" 200 "$(call "${admin}" GET /products)"
expect "JSON não expõe senhas" 0 "$(grep -c 'password_hash\|"password"' "${body}" || true)"
expect "criar inválido devolve os erros de campo" "422 validation true" \
  "$(call "${admin}" POST /products '{"name":"","category":"X","price":"a","stock":"-1"}') $(last '"\(.error) \(.errors | has("name"))"')"
expect "criar" 201 "$(call "${admin}" POST /products "{\"name\":\"Smoke $$ <i>teste</i>\",\"category\":\"Doces\",\"price\":\"3,25\",\"stock\":7}")"
id="$(last .product.id)"
expect "nome volta como foi digitado (o front escapa)" "Smoke $$ <i>teste</i>" "$(last .product.name)"
expect "produto criado aparece na busca" 1 \
  "$(json "${admin}" "/products?q=Smoke+$$" "[.products[] | select(.id == ${id})] | length")"
expect "atualizar" 200 "$(call "${admin}" PUT "/products/${id}" '{"name":"Smoke editado","category":"Bolos","price":"1234","stock":"40"}')"
expect "preço normalizado com duas casas" "1234.00 40" "$(last '"\(.product.price) \(.product.stock)"')"
expect "rota antiga de edição não existe" 404 "$(call "${admin}" GET "/products/${id}/edit")"

echo "== usuários e papéis"
email="smoke-$$@bakery.local"
expect "criar atendente" 201 "$(call "${admin}" POST /users "{\"name\":\"Atendente $$\",\"email\":\"${email}\",\"password\":\"atende123\",\"role\":\"clerk\"}")"
uid="$(last .user.id)"
expect "e-mail duplicado (SQLState 23505)" "422 true" \
  "$(call "${admin}" POST /users "{\"name\":\"X\",\"email\":\"${email^^}\",\"password\":\"atende123\",\"role\":\"clerk\"}") $(last '.errors | has("email")')"
expect "admin não exclui a si mesmo" "409 own" "$(status_of "${admin}" DELETE "/users/${admin_id}")"
expect "login do atendente" 200 "$(login "${clerk}" "${email}" atende123)"
expect "atendente não administra usuários" "403 forbidden" "$(status_of "${clerk}" GET /users)"
expect "atendente não exclui produto" 403 "$(call "${clerk}" DELETE "/products/${id}")"
expect "atendente edita produto" 200 "$(call "${clerk}" PUT "/products/${id}" '{"name":"Smoke editado","category":"Bolos","price":"1234","stock":"40"}')"
expect "admin exclui produto" 204 "$(call "${admin}" DELETE "/products/${id}")"
expect "excluído some" "404 not-found" "$(status_of "${admin}" GET "/products/${id}")"

echo "== pedidos do iFood (Kafka)"
before="$(last_order)"
expect "simular publica no Kafka" 202 "$(call "${clerk}" POST /orders/simulations)"
"${sim}" 1 --invalid >/dev/null
WORKER_MAX_CYCLES="${SMOKE_WORKER_CYCLES:-6}" "${worker}" >"${tmp}/worker.log" 2>&1
expect "worker processou o pedido (novo ou idempotente)" 1 \
  "$(at_least_one "$(events "${tmp}/worker.log" '.event == "order.written" or .event == "order.duplicate"')")"
expect "malformada foi para a DLQ" 1 "$(at_least_one "$(events "${tmp}/worker.log" '.event == "message.invalid"')")"
expect "worker: toda linha do log é JSON do serviço" 0 \
  "$(jq -Rn '[inputs | select(length > 0) | (fromjson? // {}) | select(.service != "bakery-worker")] | length' "${tmp}/worker.log")"
order="$(last_order)"
expect "pedido novo no painel" 1 "$([[ -n "${order}" && "${order}" != "${before}" ]] && echo 1 || echo 0)"
expect "pedido chega RECEBIDO, com as ações possíveis" "RECEIVED confirm,cancel" \
  "$(json "${clerk}" "/orders/${order}" '"\(.order.status) \(.order.actions | join(","))"')"
transition="/orders/${order}/transitions"
expect "confirmar" "200 CONFIRMED" "$(call "${clerk}" POST "${transition}" '{"action":"confirm","from":"RECEIVED"}') $(last .order.status)"
expect "confirmar de novo é conflito" "409 conflict" "$(status_of "${clerk}" POST "${transition}" '{"action":"confirm","from":"RECEIVED"}')"
expect "entregar sem despachar é conflito" "409 conflict" "$(status_of "${clerk}" POST "${transition}" '{"action":"deliver","from":"CONFIRMED"}')"
expect "cancelar" "200 CANCELLED" "$(call "${clerk}" POST "${transition}" '{"action":"cancel","from":"CONFIRMED"}') $(last .order.status)"
expect "filtro por status" "200 CANCELLED" "$(call "${clerk}" GET '/orders?status=CANCELLED') $(last .status)"

echo "== caixa (PDV)"
expect "criar produto do PDV" 201 \
  "$(call "${admin}" POST /products "{\"name\":\"PDV Smoke $$\",\"category\":\"Doces\",\"price\":\"2,50\",\"stock\":\"10\",\"minimum_stock\":\"2\"}")"
product="$(last .product.id)"
stock() { json "${admin}" "/products/${product}" '.product.stock'; }
expect "estoque inicial entra no livro" "inbound 10" \
  "$(json "${admin}" "/products/${product}" '.movements[0] | "\(.kind) \(.quantity)"')"
opened=0
open_at_terminal "${clerk}"
if [[ "$(json "${clerk}" /register '.register')" == "null" ]]; then
  expect "abrir caixa" 201 "$(call "${clerk}" POST /register '{"cash_float":"100,00"}')"
  opened=1
else
  echo "aviso caixa já estava aberto: o fechamento não será testado"
fi
expect "só um caixa aberto" "409 already-open" "$(status_of "${clerk}" POST /register '{"cash_float":"50"}')"
trace_sale="abcdef0123456789abcdef0123456789"
expect "venda em dinheiro" 201 \
  "$(call "${clerk}" POST /register/sales "{\"items\":[{\"product_id\":${product},\"quantity\":3}],\"method\":\"cash\",\"received\":\"10\"}" \
     "00-${trace_sale}-1234567890abcdef-01")"
cash="$(last .sale.id)"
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
  "$(json "${clerk}" "/sales/${cash}" '.sale | "\(.status) \(.total) \(.change_due)"')"
expect "venda baixa o estoque pelo livro" "7 sale -3" \
  "$(stock) $(json "${admin}" "/products/${product}" '.movements[0] | "\(.kind) \(.quantity)"')"
expect "estoque insuficiente" "422 true" "$(sale "${clerk}" "${product}" 99 '{"method":"debit"}') $(last '.errors | has("items")')"
sale "${clerk}" "${product}" 1 '{"method":"cash","received":"1"}' >/dev/null
expect "troco insuficiente" "O valor recebido é menor que o total." "$(last .errors.received)"
expect "venda PIX" 201 "$(sale "${clerk}" "${product}" 1 '{"discount":"10%","method":"pix"}')"
pix="$(last .sale.id)"
expect "PIX pendente com BR Code e QR" "PENDING 2.25 000201 true" \
  "$(json "${clerk}" "/sales/${pix}" '"\(.sale.status) \(.sale.total) \(.pix.copy_paste[0:6]) \(.pix.qr.size > 20)"')"
expect "atendente cancela PIX pendente" "200 CANCELLED" \
  "$(call "${clerk}" POST "/sales/${pix}/cancellation" '{"reason":"cliente desistiu"}') $(last .sale.status)"
expect "atendente não cancela venda paga" "403 forbidden" "$(status_of "${clerk}" POST "/sales/${cash}/cancellation" '{}')"
expect "admin cancela venda paga" "200 CANCELLED" "$(call "${admin}" POST "/sales/${cash}/cancellation" '{"reason":"smoke"}') $(last .sale.status)"
expect "cancelar de novo é conflito" "409 conflict" "$(status_of "${admin}" POST "/sales/${cash}/cancellation" '{}')"
expect "cancelamentos devolvem o estoque" 10 "$(stock)"
expect "criar produto da promoção" 201 \
  "$(call "${admin}" POST /products "{\"name\":\"Promo Smoke $$\",\"category\":\"Doces\",\"price\":\"4,00\",\"stock\":\"10\"}")"
promo_product="$(last .product.id)"
expect "atendente não gerencia promoções" 403 "$(call "${clerk}" GET /promotions)"
expect "promoção inválida" 422 "$(call "${admin}" POST /promotions "{\"name\":\"X\",\"kind\":\"buy_x_pay_y\",\"product_id\":${promo_product},\"buy\":2,\"pay\":2}")"
expect "criar leve 3 pague 2" 201 \
  "$(call "${admin}" POST /promotions "{\"name\":\"Leve 3 Smoke $$\",\"kind\":\"buy_x_pay_y\",\"product_id\":${promo_product},\"buy\":3,\"pay\":2}")"
promo="$(last .promotion.id)"
expect "PDV recebe a promoção (o front descreve a regra)" "buy_x_pay_y 3 2" \
  "$(json "${clerk}" /register "[.promotions[] | select(.id == ${promo})][0] | \"\(.kind) \(.buy) \(.pay)\"")"
expect "CPF inválido na nota" "422 true" "$(sale "${clerk}" "${promo_product}" 3 '{"method":"debit","cpf":"111.111.111-11"}') $(last '.errors | has("cpf")')"
expect "venda com promoção e CPF" 201 "$(sale "${clerk}" "${promo_product}" 3 '{"method":"debit","cpf":"529.982.247-25"}')"
promo_sale="$(last .sale.id)"
expect "leve 3 pague 2 desconta uma unidade" "12.00 4.00 8.00 ***.982.247-** Leve 3 Smoke $$" \
  "$(json "${clerk}" "/sales/${promo_sale}" '.sale | "\(.subtotal) \(.promotion_discount) \(.total) \(.receipt_cpf) \(.items[0].promotion)"')"
expect "CPF completo não vai ao JSON" null "$(json "${clerk}" "/sales/${promo_sale}" '.sale.cpf')"
expect "desativar promoção" "200 false" "$(call "${admin}" PUT "/promotions/${promo}/active" '{"active":false}') $(last .promotion.active)"
expect "desativar de novo não reativa" "200 false" "$(call "${admin}" PUT "/promotions/${promo}/active" '{"active":false}') $(last .promotion.active)"
sale "${clerk}" "${promo_product}" 3 '{"method":"debit"}' >/dev/null
expect "sem promoção, preço cheio" "12.00 0.00" \
  "$(json "${clerk}" "/sales/$(last .sale.id)" '.sale | "\(.total) \(.promotion_discount)"')"

expect "sangria" 201 "$(call "${clerk}" POST /register/movements '{"kind":"withdrawal","value":"5","reason":"smoke"}')"
expect "sangria sem motivo" "422 true" "$(call "${clerk}" POST /register/movements '{"kind":"withdrawal","value":"5"}') $(last '.errors | has("reason")')"
if [[ "${opened}" == 1 ]]; then
  expect "esperado na gaveta" "95.00" "$(json "${clerk}" /register/closing '.reconciliation.expected_cash')"
  expect "fechar caixa" 201 "$(call "${clerk}" POST /register/closing '{"counted":"94,50"}')"
  register="$(last .register.id)"
  expect "diferença do fechamento" "-0.50" "$(json "${clerk}" "/registers/${register}" '.reconciliation.difference')"
  expect "sem caixa aberto não há fechamento" "409 no-register" "$(status_of "${clerk}" GET /register/closing)"
fi

echo "== lojas e terminais"
store_name="Loja Smoke $$"
cnpj="$(valid_cnpj "112223330$(printf '%03d' $(($$ % 1000)))")"
expect "atendente não vê lojas" 403 "$(call "${clerk}" GET /stores)"
expect "CNPJ inválido" "422 true" "$(call "${admin}" POST /stores "{\"name\":\"X $$\",\"cnpj\":\"11.222.333/0001-00\"}") $(last '.errors | has("cnpj")')"
expect "horário de fechamento antes da abertura" 422 \
  "$(call "${admin}" POST /stores "{\"name\":\"Y $$\",\"opens\":\"20:00\",\"closes\":\"06:00\"}")"
expect "criar loja" 201 \
  "$(call "${admin}" POST /stores "{\"name\":\"${store_name}\",\"cnpj\":\"${cnpj}\",\"city\":\"Campinas\",\"region\":\"Interior Smoke\",\"address\":\"Rua A, 1\",\"timezone\":\"America/Sao_Paulo\",\"opens\":\"6:00\",\"closes\":\"20:00\"}")"
store="$(last .store.id)"
expect "loja com região, endereço e horário" "Interior Smoke|Rua A, 1|06:00|20:00|America/Sao_Paulo" \
  "$(json "${admin}" /stores "[.stores[] | select(.id == ${store})][0] | \"\(.region)|\(.address)|\(.opens)|\(.closes)|\(.timezone)\"")"
expect "região nova entra na lista" true "$(json "${admin}" /stores '.regions | index("Interior Smoke") != null')"
expect "CNPJ guardado só com os dígitos (o front formata)" "${cnpj}" \
  "$(json "${admin}" /stores "[.stores[] | select(.id == ${store})][0].cnpj")"
expect "nome de loja repetido" 422 "$(call "${admin}" POST /stores "{\"name\":\"loja smoke $$\"}")"
expect "criar terminal" 201 "$(call "${admin}" POST "/stores/${store}/terminals" '{"name":"Balcão 2"}')"
term="$(last .terminal.id)"
expect "terminal repetido" "422 true" "$(call "${admin}" POST "/stores/${store}/terminals" '{"name":"balcão 2"}') $(last '.errors | has("name")')"
expect "terminal em loja inexistente" 404 "$(call "${admin}" POST /stores/999999999/terminals '{"name":"X"}')"
clerk2="${tmp}/clerk2.cookies"
expect "segunda sessão do atendente" 200 "$(login "${clerk2}" "${email}" atende123)"
expect "com vários terminais, o PDV pede a escolha" "409 terminal-required" "$(status_of "${clerk2}" GET /register)"
expect "terminal inexistente" "422 true" "$(call "${clerk2}" PUT /session/terminal '{"terminal_id":999999999}') $(last '.errors | has("terminal_id")')"
expect "escolher o terminal da loja nova" "200 ${term} ${store_name}" \
  "$(call "${clerk2}" PUT /session/terminal "{\"terminal_id\":${term}}") $(last '"\(.user.terminal_id) \(.user.store)"')"
expect "o terminal novo começa fechado" null "$(json "${clerk2}" /register '.register')"
expect "abrir caixa no terminal novo" 201 "$(call "${clerk2}" POST /register '{"cash_float":"20"}')"
expect "loja nova começa sem estoque" "${store_name} 0" \
  "$(json "${clerk2}" "/products/${promo_product}" '"\(.store) \(.product.stock)"')"
expect "sem estoque na loja nova, a venda é recusada" 422 "$(sale "${clerk2}" "${promo_product}" 1 '{"method":"credit"}')"
low_at_store() { json "${admin}" /dashboard "[.low_stock[] | select(.store_id == ${store})] | length"; }
expect "loja sem movimento não enche a reposição" 0 "$(low_at_store)"
expect "entrada no estoque da loja nova" "201 5" \
  "$(call "${clerk2}" POST "/products/${promo_product}/movements" '{"kind":"inbound","quantity":"5","reason":"abastecimento"}') $(last .balance)"
promo_hq="$(json "${admin}" "/products/${promo_product}" '.product.stock')"
sale "${clerk2}" "${promo_product}" 1 '{"method":"credit"}' >/dev/null
expect "venda é da loja do terminal" "${store_name}" "$(last .sale.store)"
expect "venda baixa só o estoque da loja do terminal" "4 ${promo_hq}" \
  "$(json "${clerk2}" "/products/${promo_product}" '.product.stock') $(json "${admin}" "/products/${promo_product}" '.product.stock')"
expect "livro da loja nova não mostra a Matriz" "sale inbound" \
  "$(json "${clerk2}" "/products/${promo_product}" '[.movements[].kind] | join(" ")')"
expect "painel do admin mostra a reposição da loja nova" 1 "$(low_at_store)"
expect "produto mostra o saldo de cada loja" 4 \
  "$(json "${admin}" "/products/${promo_product}" "[.stores[] | select(.store_id == ${store})][0].stock")"
expect "painel mostra a loja" "${store_name} 1 4.00" \
  "$(json "${admin}" /dashboard "[.stores[] | select(.store == \"${store_name}\")][0] | \"\(.store) \(.n) \(.total)\"")"
expect "caixas abertos na rede" 1 "$(at_least_one "$(json "${admin}" /dashboard '.open_registers')")"
expect "não desativa terminal com caixa aberto" "409 with-register" "$(status_of "${admin}" DELETE "/terminals/${term}")"
expect "fechar o caixa do terminal novo" 201 "$(call "${clerk2}" POST /register/closing '{"counted":"20"}')"
expect "desativar terminal" 204 "$(call "${admin}" DELETE "/terminals/${term}")"
expect "terminal desativado sai da escolha" 0 \
  "$(json "${clerk2}" /terminals "[.terminals[] | select(.id == ${term})] | length")"

echo "== livro de estoque"
expect "lançar perda" 201 \
  "$(call "${clerk}" POST "/products/${product}/movements" '{"kind":"loss","quantity":"2","reason":"queimou"}')"
expect "perda sem estoque suficiente" "422 true" \
  "$(call "${clerk}" POST "/products/${product}/movements" '{"kind":"loss","quantity":"50","reason":"x"}') $(last '.errors | has("quantity")')"
expect "movimento inválido aponta o campo" "422 true" \
  "$(call "${clerk}" POST "/products/${product}/movements" '{"kind":"nope","quantity":"1","reason":"x"}') $(last '.errors | has("kind")')"
call "${admin}" PUT "/products/${product}" '{"name":"PDV Smoke","category":"Doces","price":"2,50","stock":"12","minimum_stock":"2"}' >/dev/null
expect "edição vira ajuste no livro" "adjustment 4" \
  "$(json "${admin}" "/products/${product}" '.movements[0] | "\(.kind) \(.quantity)"')"

echo "== encomendas"
customer_email="smoke-$$@customer.local"
pickup_day="$(TZ=America/Sao_Paulo date -d '+2 hour' +%F)"
pickup_hour="$(TZ=America/Sao_Paulo date -d '+2 hour' +%H:%M)"
expect "encomenda inválida" 422 "$(call "${clerk}" POST /preorders '{"customer":"","value":"0"}')"
expect "criar encomenda" 201 \
  "$(call "${clerk}" POST /preorders "{\"customer\":\"Cliente $$\",\"phone\":\"11999990000\",\"email\":\"${customer_email}\",\"description\":\"Bolo smoke\",\"value\":\"120,00\",\"deposit\":\"40\",\"date\":\"${pickup_day}\",\"hour\":\"${pickup_hour}\"}")"
preorder="$(last .preorder.id)"
expect "saldo da encomenda" "80.00" "$(json "${clerk}" "/preorders/${preorder}" '.preorder.balance')"
expect "encomenda na agenda" 1 \
  "$(json "${clerk}" /preorders "[.agenda[].preorders[] | select(.id == ${preorder})] | length")"
expect "agenda traz o dia de hoje para o front nomear os dias" "$(TZ=America/Sao_Paulo date +%F)" "$(json "${clerk}" /preorders .today)"
expect "marcar pronta" "200 READY" \
  "$(call "${clerk}" POST "/preorders/${preorder}/transitions" '{"action":"ready","from":"SCHEDULED"}') $(last .preorder.status)"
expect "transição proibida" "409 conflict" "$(status_of "${clerk}" POST "/preorders/${preorder}/transitions" '{"action":"produce","from":"READY"}')"

echo "== painel, relatórios, auditoria e conta"
expect "painel" "200 true" "$(call "${clerk}" GET /dashboard) $(last 'has("indicators")')"
expect "opções dos formulários" "cash,debit,credit,pix" "$(json "${clerk}" /options '.payment_methods | join(",")')"
expect "atendente não vê relatórios" 403 "$(call "${clerk}" GET /reports)"
expect "relatório do período" "200 true" "$(call "${admin}" GET /reports) $(last 'has("indicators")')"
csv_headers="$(curl -s -D - -o /dev/null -b "${admin}" "${base}/api/reports/sales.csv")"
expect "CSV para download" 1 "$(grep -ci '^content-disposition: attachment; filename="sales-' <<<"${csv_headers}")"
expect "CSV com cabeçalho pt-BR" "venda;data;operador;forma;status;subtotal;desconto;total;itens" \
  "$(curl -s -b "${admin}" "${base}/api/reports/sales.csv" | head -1 | tr -d '\r')"
expect "auditoria registra o cancelamento" 1 \
  "$(json "${admin}" '/audit?action=sale' "[.records[] | select(.action == \"sale.cancel\" and .entity_id == ${cash})] | length")"
expect "atendente não vê auditoria" 403 "$(call "${clerk}" GET /audit)"
expect "troca de senha confere a atual" 422 \
  "$(call "${clerk}" PUT /account/password '{"current":"wrong","new":"12345678","confirmation":"12345678"}')"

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
expect "outbox entregue" 0 "$(json "${admin}" /dashboard '.outbox.pending')"
emails="$(curl -s "${mailpit}/search?query=to:${customer_email}" | jq -r '[.messages[].Subject] | sort | join("|")')"
expect "e-mails ao cliente no Mailpit" \
  "Encomenda #${preorder} confirmada|Lembrete: retirada da encomenda #${preorder}|Sua encomenda #${preorder} está pronta" "${emails}"
expect "excluir produto do PDV" 204 "$(call "${admin}" DELETE "/products/${product}")"
expect "excluir produto da promoção" 204 "$(call "${admin}" DELETE "/products/${promo_product}")"

echo "== limpeza e logout"
expect "excluir atendente" 204 "$(call "${admin}" DELETE "/users/${uid}")"
expect "sessão do excluído deixa de valer" 401 "$(call "${clerk}" GET /products)"
expect "logout" 204 "$(call "${admin}" DELETE /session)"
expect "sessão encerrada" 401 "$(call "${admin}" GET /products)"
expect "rota inexistente" "404 not-found" "$(status_of "${admin}" GET /nothing)"

if [[ "${failures}" -ne 0 ]]; then
  echo "--- log do servidor ---"; cat "${log}"
  echo "--- log do worker ---"; cat "${tmp}/worker.log" 2>/dev/null || true
  echo "--- log das tarefas ---"; cat "${tmp}/jobs.log" 2>/dev/null || true
  exit 1
fi
echo "smoke: todas as verificações passaram"
