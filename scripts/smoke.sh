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
# com SIGINT ignorado, e um wrapper (scripts/em-container/) não poderia
# capturá-lo.
# O grupo do smoke é próprio; pode coexistir com o worker normal.
# WEB, WORKER, SIMULADOR e TAREFAS podem ser os links de scripts/em-container/
# (`make docker-smoke`), que rodam cada binário num container.
set -euo pipefail

web="${1:?uso: scripts/smoke.sh WEB WORKER SIMULADOR}"
worker="${2:?uso: scripts/smoke.sh WEB WORKER SIMULADOR}"
sim="${3:?uso: scripts/smoke.sh WEB WORKER SIMULADOR TAREFAS}"
tarefas="${4:?uso: scripts/smoke.sh WEB WORKER SIMULADOR TAREFAS}"
mailpit="${MAILPIT_API:-http://127.0.0.1:8025/api/v1}"
command -v jq >/dev/null || { echo "smoke: precisa do jq"; exit 1; }
port="${SMOKE_PORT:-18181}"
base="http://127.0.0.1:${port}"
admin_email="${ADMIN_EMAIL:-admin@padaria.local}"
if [[ -n "${ADMIN_SENHA_FILE:-}" && -z "${ADMIN_SENHA:-}" ]]; then
  admin_senha="$(tr -d '[:space:]' < "${ADMIN_SENHA_FILE}")"
else
  admin_senha="${ADMIN_SENHA:-padaria123}"
fi
tmp="$(mktemp -d)"
log="${tmp}/web.log"
adm="${tmp}/admin.cookies"
atd="${tmp}/atendente.cookies"
falhas=0
export KAFKA_GROUP="${SMOKE_KAFKA_GROUP:-padaria-smoke-$$}"

PORT="${port}" "${web}" >"${log}" 2>&1 &
web_pid=$!
trap 'kill -TERM "${web_pid}" 2>/dev/null || true; wait "${web_pid}" 2>/dev/null || true; rm -r "${tmp}"' EXIT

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

# csrf COOKIES -> token anti-CSRF da sessão do jar: SHA-256 de "csrf:" e dos
# bytes do token de sessão (padaria.util.seguranca/csrf). Vazio sem sessão.
csrf() {
  local t
  t="$(awk -F'\t' '$6 == "padaria_sessao" {print $7}' "$1" 2>/dev/null | tail -1)"
  [[ -n "${t}" ]] && python3 -c 'import hashlib, sys
print(hashlib.sha256(b"csrf:" + bytes.fromhex(sys.argv[1])).hexdigest())' "${t}"
  return 0
}

# req COOKIES MÉTODO CAMINHO [DADOS] [TRACEPARENT] -> código e destino sem a base
req() {
  local jar="$1" metodo="$2" caminho="$3" token
  local args=(-s -o /dev/null -w '%{http_code} %{redirect_url}' -b "${jar}" -c "${jar}" -X "${metodo}")
  token="$(csrf "${jar}")"
  [[ "${metodo}" == POST && -n "${token}" && -z "${SEM_CSRF:-}" ]] && args+=(-H "X-CSRF-Token: ${token}")
  [[ $# -ge 4 ]] && args+=(--data "$4")
  [[ $# -ge 5 ]] && args+=(-H "traceparent: $5")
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
# eventos ARQUIVO FILTRO-JQ -> quantas linhas JSON do log passam no filtro
eventos() { jq -Rn "[inputs | fromjson? | select($2)] | length" "$1"; }

# json COOKIES CAMINHO FILTRO-JQ [DADOS] -> valor extraído da resposta JSON
json() {
  local args=(-s -b "$1" -H 'Accept: application/json')
  [[ $# -ge 4 ]] && args+=(--data "$4" -H "X-CSRF-Token: $(csrf "$1")")
  curl "${args[@]}" "${base}$2" | jq -r "$3"
}

# id_da_venda "303 /caixa/vendas/12?msg=..." -> 12
id_do_destino() { sed -E 's#.*/([0-9]+)\?.*#\1#' <<<"$1"; }

# cnpj_valido 8+4 DÍGITOS -> CNPJ de 14 dígitos com os verificadores (módulo 11)
cnpj_valido() {
  local d="$1" pesos soma i dv
  for pesos in "5 4 3 2 9 8 7 6 5 4 3 2" "6 5 4 3 2 9 8 7 6 5 4 3 2"; do
    soma=0; i=0
    for w in ${pesos}; do soma=$((soma + ${d:i:1} * w)); i=$((i + 1)); done
    dv=$((soma % 11 < 2 ? 0 : 11 - soma % 11)); d="${d}${dv}"
  done
  echo "${d}"
}

# abrir_no_terminal COOKIES: se o PDV pedir o terminal, escolhe o primeiro ativo
abrir_no_terminal() {
  if [[ "$(req "$1" GET /caixa)" == "303 /caixa/terminal" ]]; then
    local t; t="$(json "$1" /caixa/terminal '.dados.terminais[0].id')"
    esperar "escolher terminal" "303 /caixa?msg=terminal" "$(req "$1" POST /caixa/terminal "terminal_id=${t}")"
  fi
}

ultimo_pedido() { # vazio quando ainda não há pedidos (banco novo)
  pagina "${adm}" /pedidos | { grep -oE 'href="/pedidos/[0-9]+"' || true; } | tr -dc '0-9\n' | sort -n | tail -1
}

echo "== acesso e sessão"
: >"${adm}"
esperar "health público" 200 "$(codigo "${adm}" GET /health)"
trace="1234567890abcdef1234567890abcdef"
trace_resposta="$(curl -fsS -D - -o /dev/null \
  -H "traceparent: 00-${trace}-1234567890abcdef-01" "${base}/health?q=sonda_privada" |
  awk 'tolower($1) == "x-trace-id:" {gsub(/\r/, "", $2); print $2}')"
esperar "resposta ecoa trace ID W3C" "$trace" "$trace_resposta"
esperar "log JSON correlaciona HTTP sem query string" true \
  "$(jq -Rsr --arg id "$trace" 'split("\n") | map(try fromjson catch empty) |
    any(.evento == "http.resposta" and .trace_id == $id and .caminho == "/health" and
        .status == 200 and (.duracao_us >= 0))' "$log")"
esperar "sem sessão vai para o login" "303 /login?proximo=/produtos/1" "$(req "${adm}" GET /produtos/1)"
esperar "painel sem sessão vai para o login sem parâmetro" "303 /login" "$(req "${adm}" GET /painel)"
esperar "página de login" 200 "$(codigo "${adm}" GET /login)"
esperar "login fornece dados para o React" 1 \
  "$(curl -s -H 'Accept: application/json' "${base}/login" | grep -c '"pagina":"login"')"
esperar "senha errada" 401 "$(login "${adm}" "${admin_email}" errada)"
esperar "login do admin" 303 "$(login "${adm}" "${admin_email}" "${admin_senha}")"
esperar "cookie HttpOnly gravado" 1 "$(grep -c '^#HttpOnly_127.0.0.1.*padaria_sessao' "${adm}")"
forjado="padaria_sessao=$(printf 'a%.0s' {1..64})"
esperar "token forjado é ignorado" 303 \
  "$(curl -s -o /dev/null -w '%{http_code}' -H "Cookie: ${forjado}" "${base}/produtos")"
bloqueio="bloqueio-$$@padaria.local"
for _ in 1 2 3 4 5; do login "${tmp}/bloqueio.cookies" "${bloqueio}" errada >/dev/null; done
esperar "6ª tentativa do mesmo e-mail é bloqueada" 429 "$(login "${tmp}/bloqueio.cookies" "${bloqueio}" errada)"
token_adm="$(csrf "${adm}")"
esperar "CSRF: header da resposta traz o token da sessão" "${token_adm}" \
  "$(curl -s -D - -o /dev/null -b "${adm}" "${base}/painel" | tr -d '\r' | awk -F': ' 'tolower($1) == "x-csrf-token" {print $2}')"
esperar "CSRF: formulário POST do HTML recebe o campo oculto" 1 \
  "$(pelo_menos_um "$(pagina "${adm}" /usuarios | grep -c "name=\"_csrf\" value=\"${token_adm}\"")")"
esperar "CSRF: POST autenticado sem token é recusado" 403 \
  "$(SEM_CSRF=1 codigo "${adm}" POST /produtos 'nome=CSRF&categoria=X&preco=1&estoque=1')"
esperar "CSRF: token de outra sessão é recusado" 403 \
  "$(curl -s -o /dev/null -w '%{http_code}' -b "${adm}" -H "X-CSRF-Token: $(printf 'b%.0s' {1..64})" \
     --data 'nome=CSRF&categoria=X&preco=1&estoque=1' "${base}/produtos")"
esperar "CSRF: campo _csrf do formulário também vale" "303 /produtos?msg=criado" \
  "$(SEM_CSRF=1 req "${adm}" POST /produtos "nome=CSRF+$$&categoria=Doces&preco=1&estoque=1&_csrf=${token_adm}")"
esperar "bloqueio não afeta outro e-mail" 401 "$(login "${tmp}/bloqueio.cookies" "outro-$$@padaria.local" errada)"

echo "== prontidão e métricas"
esperar "ready com banco e esquema" "pronto ok true" \
  "$(curl -s "${base}/ready" | jq -r '"\(.status) \(.banco) \(.esquema == .esquema_esperado)"')"
metricas="$(curl -s "${base}/metrics")"
esperar "metrics: contador por rota, método e status" 1 \
  "$(grep -c '^padaria_http_requisicoes_total{rota="/login",metodo="post",status="429"} 1$' <<<"${metricas}")"
esperar "metrics: histograma de duração" 1 "$(grep -c '^padaria_http_duracao_segundos_bucket{le="+Inf"} ' <<<"${metricas}")"
esperar "metrics: banco disponível" "padaria_banco_disponivel 1" "$(grep '^padaria_banco_disponivel ' <<<"${metricas}")"
esperar "metrics: rota com parâmetro vira padrão" 1 \
  "$(pelo_menos_um "$(grep -c 'rota="/produtos/:id"' <<<"${metricas}")")"

echo "== produtos (admin)"
nome_url="Smoke+$$+%3Ci%3Eteste%3C%2Fi%3E"
esperar "lista" 200 "$(codigo "${adm}" GET /produtos)"
json="$(curl -s -b "${adm}" -H 'Accept: application/json' "${base}/produtos")"
esperar "produtos fornece dados para o React" 1 "$(grep -c '"pagina":"produtos"' <<<"${json}")"
esperar "JSON não expõe senhas" 0 "$(grep -c 'senha_hash\|"senha"' <<<"${json}" || true)"
esperar "JSON entrega erros dos campos" 1 \
  "$(curl -s -b "${adm}" -H 'Accept: application/json' -H "X-CSRF-Token: $(csrf "${adm}")" \
    --data 'nome=&categoria=X&preco=a&estoque=-1' "${base}/produtos" | grep -c '"erros":{')"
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
esperar "worker processou o pedido (novo ou idempotente)" 1 \
  "$(pelo_menos_um "$(eventos "${tmp}/worker.log" '.evento == "pedido.gravado" or .evento == "pedido.duplicado"')")"
esperar "malformada foi para a DLQ" 1 "$(pelo_menos_um "$(eventos "${tmp}/worker.log" '.evento == "mensagem.invalida"')")"
esperar "worker: toda linha do log é JSON do serviço" 0 \
  "$(jq -Rn '[inputs | select(length > 0) | (fromjson? // {}) | select(.servico != "padaria-worker")] | length' "${tmp}/worker.log")"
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

echo "== caixa (PDV)"
esperar "criar produto do PDV" "303 /produtos?msg=criado" \
  "$(req "${adm}" POST /produtos "nome=PDV+Smoke+$$&categoria=Doces&preco=2%2C50&estoque=10&estoque_minimo=2")"
produto="$(json "${adm}" "/produtos?q=PDV+Smoke+$$" '.dados.produtos[0].id')"
estoque() { json "${adm}" "/produtos/${produto}" '.dados.produto.estoque'; }
esperar "estoque inicial entra no livro" "entrada 10" \
  "$(json "${adm}" "/produtos/${produto}" '.dados.movimentos[0] | "\(.tipo) \(.quantidade)"')"
abriu=0
abrir_no_terminal "${atd}"
if [[ "$(json "${atd}" /caixa '.pagina')" == "caixa-fechado" ]]; then
  esperar "abrir caixa" "303 /caixa?msg=aberto" "$(req "${atd}" POST /caixa/abrir 'fundo=100%2C00')"
  abriu=1
else
  echo "aviso caixa já estava aberto: o fechamento não será testado"
fi
esperar "só um caixa aberto" "303 /caixa?msg=ja-aberto" "$(req "${atd}" POST /caixa/abrir 'fundo=50')"
trace_venda="abcdef0123456789abcdef0123456789"
r="$(req "${atd}" POST /caixa/vendas "q_${produto}=3&forma=dinheiro&recebido=10" \
  "00-${trace_venda}-1234567890abcdef-01")"
dinheiro="$(id_do_destino "${r}")"
esperar "venda em dinheiro" "303 /caixa/vendas/${dinheiro}?msg=registrada" "${r}"
if [[ -n "${PADARIA_TEMPO_URL:-}" ]]; then
  trace_achado=false
  for _ in $(seq 1 30); do
    if curl -fsS --max-time 2 "${PADARIA_TEMPO_URL}/api/traces/${trace_venda}" 2>/dev/null |
      jq -e '[(.batches // .resourceSpans)[]?.scopeSpans[]?.spans[]?] as $spans
             | any($spans[]; .name == "HTTP POST" and
                 (.spanId as $id | any($spans[];
                   .name == "postgresql update" and .parentSpanId == $id)))' >/dev/null; then
      trace_achado=true
      break
    fi
    sleep 1
  done
  esperar "Tempo recebeu trace da venda com span JDBC filho" true "$trace_achado"
fi
esperar "total e troco com BigDecimal" "PAGA 7.50 2.50" \
  "$(json "${atd}" "/caixa/vendas/${dinheiro}" '.dados.venda | "\(.status) \(.total) \(.troco)"')"
esperar "venda baixa o estoque pelo livro" "7 venda -3" \
  "$(estoque) $(json "${adm}" "/produtos/${produto}" '.dados.movimentos[0] | "\(.tipo) \(.quantidade)"')"
esperar "estoque insuficiente" 422 "$(codigo "${atd}" POST /caixa/vendas "q_${produto}=99&forma=debito")"
esperar "troco insuficiente" "O valor recebido é menor que o total." \
  "$(json "${atd}" /caixa/vendas '.dados.erros.recebido' "q_${produto}=1&forma=dinheiro&recebido=1")"
r="$(req "${atd}" POST /caixa/vendas "q_${produto}=1&desconto=10%25&forma=pix")"
pix="$(id_do_destino "${r}")"
esperar "PIX pendente com BR Code e QR" "PENDENTE 2.25 000201 true" \
  "$(json "${atd}" "/caixa/vendas/${pix}" '"\(.dados.venda.status) \(.dados.venda.total) \(.dados.pix.copia_e_cola[0:6]) \(.dados.pix.qr.tamanho > 20)"')"
esperar "atendente cancela PIX pendente" "303 /caixa/vendas/${pix}?msg=cancelada" \
  "$(req "${atd}" POST "/caixa/vendas/${pix}/cancelar" 'motivo=cliente+desistiu')"
esperar "atendente não cancela venda paga" 403 "$(codigo "${atd}" POST "/caixa/vendas/${dinheiro}/cancelar")"
esperar "admin cancela venda paga" "303 /caixa/vendas/${dinheiro}?msg=cancelada" \
  "$(req "${adm}" POST "/caixa/vendas/${dinheiro}/cancelar" 'motivo=smoke')"
esperar "cancelar de novo é conflito" "303 /caixa/vendas/${dinheiro}?msg=conflito" \
  "$(req "${adm}" POST "/caixa/vendas/${dinheiro}/cancelar")"
esperar "cancelamentos devolvem o estoque" 10 "$(estoque)"
esperar "criar produto da promoção" "303 /produtos?msg=criado" \
  "$(req "${adm}" POST /produtos "nome=Promo+Smoke+$$&categoria=Doces&preco=4%2C00&estoque=10")"
promo_produto="$(json "${adm}" "/produtos?q=Promo+Smoke+$$" '.dados.produtos[0].id')"
esperar "atendente não gerencia promoções" 403 "$(codigo "${atd}" GET /promocoes)"
esperar "promoção inválida" 422 "$(codigo "${adm}" POST /promocoes "nome=X&tipo=leve_pague&produto_id=${promo_produto}&leve=2&pague=2")"
esperar "criar leve 3 pague 2" "303 /promocoes?msg=criada" \
  "$(req "${adm}" POST /promocoes "nome=Leve+3+Smoke+$$&tipo=leve_pague&produto_id=${promo_produto}&leve=3&pague=2")"
promo="$(json "${adm}" /promocoes "[.dados.promocoes[] | select(.nome == \"Leve 3 Smoke $$\")][0].id")"
esperar "PDV recebe a regra da promoção" "Leve 3, pague 2" \
  "$(json "${atd}" /caixa "[.dados.promocoes[] | select(.id == ${promo})][0].regra")"
esperar "CPF inválido na nota" 422 "$(codigo "${atd}" POST /caixa/vendas "q_${promo_produto}=3&forma=debito&cpf=111.111.111-11")"
r="$(req "${atd}" POST /caixa/vendas "q_${promo_produto}=3&forma=debito&cpf=529.982.247-25")"
promo_venda="$(id_do_destino "${r}")"
esperar "venda com promoção e CPF" "303 /caixa/vendas/${promo_venda}?msg=registrada" "${r}"
esperar "leve 3 pague 2 desconta uma unidade" "12.00 4.00 8.00 ***.982.247-** Leve 3 Smoke $$" \
  "$(json "${atd}" "/caixa/vendas/${promo_venda}" '.dados.venda | "\(.subtotal) \(.desconto_promocoes) \(.total) \(.cpf_nota) \(.itens[0].promocao)"')"
esperar "CPF completo não vai ao JSON" null "$(json "${atd}" "/caixa/vendas/${promo_venda}" '.dados.venda.cpf')"
esperar "desativar promoção" "303 /promocoes?msg=desativada" "$(req "${adm}" POST "/promocoes/${promo}/alternar")"
r="$(req "${atd}" POST /caixa/vendas "q_${promo_produto}=3&forma=debito")"
esperar "sem promoção, preço cheio" "12.00 0.00" \
  "$(json "${atd}" "/caixa/vendas/$(id_do_destino "${r}")" '.dados.venda | "\(.total) \(.desconto_promocoes)"')"

esperar "sangria" "303 /caixa?msg=sangria" "$(req "${atd}" POST /caixa/movimentos 'tipo=sangria&valor=5&motivo=smoke')"
esperar "sangria sem motivo" "303 /caixa?msg=movimento-invalido" "$(req "${atd}" POST /caixa/movimentos 'tipo=sangria&valor=5')"
if [[ "${abriu}" == 1 ]]; then
  caixa="$(json "${atd}" /caixa/fechamento '.dados.caixa.id')"
  esperar "esperado na gaveta" "95.00" "$(json "${atd}" /caixa/fechamento '.dados.conferencia.esperado_dinheiro')"
  esperar "fechar caixa" "303 /caixa/${caixa}?msg=fechado" "$(req "${atd}" POST /caixa/fechar 'contado=94%2C50')"
  esperar "diferença do fechamento" "-0.50" "$(json "${atd}" "/caixa/${caixa}" '.dados.conferencia.diferenca')"
fi

echo "== lojas e terminais"
loja_nome="Loja Smoke $$"
cnpj="$(cnpj_valido "112223330$(printf '%03d' $(($$ % 1000)))")"
esperar "atendente não vê lojas" 403 "$(codigo "${atd}" GET /lojas)"
esperar "CNPJ inválido" 422 "$(codigo "${adm}" POST /lojas "nome=X+$$&cnpj=11.222.333%2F0001-00")"
esperar "horário de fechamento antes da abertura" 422 \
  "$(codigo "${adm}" POST /lojas "nome=Y+$$&abre=20%3A00&fecha=06%3A00")"
esperar "criar loja" "303 /lojas?msg=loja" \
  "$(req "${adm}" POST /lojas "nome=Loja+Smoke+$$&cnpj=${cnpj}&cidade=Campinas&regiao=Interior+Smoke&endereco=Rua+A%2C+1&fuso=America%2FSao_Paulo&abre=6%3A00&fecha=20%3A00")"
loja="$(json "${adm}" /lojas "[.dados.lojas[] | select(.nome == \"${loja_nome}\")][0].id")"
esperar "loja com região, endereço e horário" "Interior Smoke|Rua A, 1|06:00|20:00|America/Sao_Paulo" \
  "$(json "${adm}" /lojas "[.dados.lojas[] | select(.id == ${loja})][0] | \"\(.regiao)|\(.endereco)|\(.abre)|\(.fecha)|\(.fuso)\"")"
esperar "região nova entra na lista" true \
  "$(json "${adm}" /lojas '.dados.regioes | index("Interior Smoke") != null')"
esperar "CNPJ formatado" "${cnpj:0:2}.${cnpj:2:3}.${cnpj:5:3}/${cnpj:8:4}-${cnpj:12:2}" \
  "$(json "${adm}" /lojas "[.dados.lojas[] | select(.id == ${loja})][0].cnpj_formatado")"
esperar "nome de loja repetido" 422 "$(codigo "${adm}" POST /lojas "nome=loja+smoke+$$")"
esperar "criar terminal" "303 /lojas?msg=terminal" "$(req "${adm}" POST "/lojas/${loja}/terminais" 'nome=Balc%C3%A3o+2')"
esperar "terminal repetido" "303 /lojas?msg=terminal-repetido" "$(req "${adm}" POST "/lojas/${loja}/terminais" 'nome=balc%C3%A3o+2')"
term="$(json "${adm}" /lojas "[.dados.lojas[] | select(.id == ${loja})][0].terminais[0].id")"
atd2="${tmp}/atendente2.cookies"
esperar "segunda sessão do atendente" 303 "$(login "${atd2}" "${email}" atende123)"
esperar "com vários terminais, o PDV pergunta qual" "303 /caixa/terminal" "$(req "${atd2}" GET /caixa)"
esperar "terminal inexistente" "303 /caixa/terminal?msg=terminal-invalido" "$(req "${atd2}" POST /caixa/terminal 'terminal_id=999999999')"
esperar "escolher o terminal da loja nova" "303 /caixa?msg=terminal" "$(req "${atd2}" POST /caixa/terminal "terminal_id=${term}")"
esperar "o terminal novo começa fechado" caixa-fechado "$(json "${atd2}" /caixa '.pagina')"
esperar "abrir caixa no terminal novo" "303 /caixa?msg=aberto" "$(req "${atd2}" POST /caixa/abrir 'fundo=20')"
esperar "loja nova começa sem estoque" "${loja_nome} 0" \
  "$(json "${atd2}" "/produtos/${promo_produto}" '"\(.dados.loja) \(.dados.produto.estoque)"')"
esperar "sem estoque na loja nova, a venda é recusada" 422 \
  "$(codigo "${atd2}" POST /caixa/vendas "q_${promo_produto}=1&forma=credito")"
baixo_loja() { json "${adm}" /painel "[.dados.estoque_baixo[] | select(.loja_id == ${loja})] | length"; }
esperar "loja sem movimento não enche a reposição" 0 "$(baixo_loja)"
esperar "entrada no estoque da loja nova" "303 /produtos/${promo_produto}?msg=movimentado" \
  "$(req "${atd2}" POST "/produtos/${promo_produto}/estoque" 'tipo=entrada&quantidade=5&motivo=abastecimento')"
promo_matriz="$(json "${adm}" "/produtos/${promo_produto}" '.dados.produto.estoque')"
r="$(req "${atd2}" POST /caixa/vendas "q_${promo_produto}=1&forma=credito")"
esperar "venda é da loja do terminal" "${loja_nome}" "$(json "${atd2}" "/caixa/vendas/$(id_do_destino "${r}")" '.dados.venda.loja')"
esperar "venda baixa só o estoque da loja do terminal" "4 ${promo_matriz}" \
  "$(json "${atd2}" "/produtos/${promo_produto}" '.dados.produto.estoque') $(json "${adm}" "/produtos/${promo_produto}" '.dados.produto.estoque')"
esperar "livro da loja nova não mostra a Matriz" "venda entrada" \
  "$(json "${atd2}" "/produtos/${promo_produto}" '[.dados.movimentos[].tipo] | join(" ")')"
esperar "painel do admin mostra a reposição da loja nova" 1 "$(baixo_loja)"
esperar "produto mostra o saldo de cada loja" 4 \
  "$(json "${adm}" "/produtos/${promo_produto}" "[.dados.lojas[] | select(.loja_id == ${loja})][0].estoque")"
esperar "painel mostra a loja" "${loja_nome} 1 4.00" \
  "$(json "${adm}" /painel "[.dados.lojas[] | select(.loja == \"${loja_nome}\")][0] | \"\(.loja) \(.n) \(.total)\"")"
esperar "caixas abertos na rede" 1 "$(pelo_menos_um "$(json "${adm}" /painel '.dados.caixas_abertos')")"
esperar "não desativa terminal com caixa aberto" "303 /lojas?msg=com-caixa" "$(req "${adm}" POST "/terminais/${term}/desativar")"
caixa2="$(json "${atd2}" /caixa/fechamento '.dados.caixa.id')"
esperar "fechar o caixa do terminal novo" "303 /caixa/${caixa2}?msg=fechado" "$(req "${atd2}" POST /caixa/fechar 'contado=20')"
esperar "desativar terminal" "303 /lojas?msg=desativado" "$(req "${adm}" POST "/terminais/${term}/desativar")"
esperar "terminal desativado sai da escolha" 0 \
  "$(json "${atd2}" /caixa/terminal "[.dados.terminais[] | select(.id == ${term})] | length")"

echo "== livro de estoque"
esperar "lançar perda" "303 /produtos/${produto}?msg=movimentado" \
  "$(req "${atd}" POST "/produtos/${produto}/estoque" 'tipo=perda&quantidade=2&motivo=queimou')"
esperar "perda sem estoque suficiente" 422 \
  "$(codigo "${atd}" POST "/produtos/${produto}/estoque" 'tipo=perda&quantidade=50&motivo=x')"
esperar "edição vira ajuste no livro" "ajuste 4" \
  "$(req "${adm}" POST "/produtos/${produto}" 'nome=PDV+Smoke&categoria=Doces&preco=2%2C50&estoque=12&estoque_minimo=2' >/dev/null
     json "${adm}" "/produtos/${produto}" '.dados.movimentos[0] | "\(.tipo) \(.quantidade)"')"

echo "== encomendas"
cliente_email="smoke-$$@cliente.local"
retirada_dia="$(TZ=America/Sao_Paulo date -d '+2 hour' +%F)"
retirada_hora="$(TZ=America/Sao_Paulo date -d '+2 hour' +%H:%M)"
esperar "encomenda inválida" 422 "$(codigo "${atd}" POST /encomendas 'cliente=&valor=0')"
r="$(req "${atd}" POST /encomendas "cliente=Cliente+$$&telefone=11999990000&email=${cliente_email}&descricao=Bolo+smoke&valor=120%2C00&sinal=40&data=${retirada_dia}&hora=${retirada_hora}")"
enc="$(id_do_destino "${r}")"
esperar "criar encomenda" "303 /encomendas/${enc}?msg=criada" "${r}"
esperar "saldo da encomenda" "80.00" "$(json "${atd}" "/encomendas/${enc}" '.dados.encomenda.saldo')"
esperar "encomenda na agenda" 1 \
  "$(json "${atd}" /encomendas "[.dados.agenda[].encomendas[] | select(.id == ${enc})] | length")"
esperar "marcar pronta" "303 /encomendas/${enc}?msg=status" "$(req "${atd}" POST "/encomendas/${enc}/status" 'acao=pronta&de=AGENDADA')"
esperar "transição proibida" "303 /encomendas/${enc}?msg=conflito" "$(req "${atd}" POST "/encomendas/${enc}/status" 'acao=produzir&de=PRONTA')"

echo "== painel, relatórios, auditoria e conta"
esperar "painel" painel "$(json "${atd}" /painel '.pagina')"
esperar "atendente não vê relatórios" 403 "$(codigo "${atd}" GET /relatorios)"
esperar "relatório do período" relatorios "$(json "${adm}" /relatorios '.pagina')"
csv_headers="$(curl -s -D - -o /dev/null -b "${adm}" "${base}/relatorios/vendas.csv")"
esperar "CSV para download" 1 "$(grep -ci '^content-disposition: attachment; filename="vendas-' <<<"${csv_headers}")"
esperar "CSV com cabeçalho pt-BR" "venda;data;operador;forma;status;subtotal;desconto;total;itens" \
  "$(curl -s -b "${adm}" "${base}/relatorios/vendas.csv" | head -1 | tr -d '\r')"
esperar "auditoria registra o cancelamento" 1 \
  "$(json "${adm}" '/auditoria?acao=venda' "[.dados.registros[] | select(.acao == \"venda.cancelar\" and .entidade_id == ${dinheiro})] | length")"
esperar "atendente não vê auditoria" 403 "$(codigo "${atd}" GET /auditoria)"
esperar "troca de senha confere a atual" 422 "$(codigo "${atd}" POST /conta/senha 'atual=errada&nova=12345678&confirmacao=12345678')"

echo "== tarefas (outbox -> Kafka + e-mail)"
TAREFAS_MAX_CICLOS="${SMOKE_TAREFAS_CICLOS:-3}" TAREFAS_INTERVALO_S=1 TAREFAS_DIARIAS=nao "${tarefas}" >"${tmp}/tarefas.log" 2>&1
esperar "lembrete da véspera enfileirado" 1 \
  "$(eventos "${tmp}/tarefas.log" ".evento == \"lembrete.enfileirado\" and .encomenda_id == ${enc}")"
esperar "tarefas: toda linha do log é JSON do serviço" 0 \
  "$(jq -Rn '[inputs | select(length > 0) | (fromjson? // {}) | select(.servico != "padaria-tarefas")] | length' "${tmp}/tarefas.log")"
esperar "relay continua o trace da venda no log" 1 \
  "$(pelo_menos_um "$(eventos "${tmp}/tarefas.log" ".evento == \"outbox.entregue\" and .trace_id == \"${trace_venda}\"")")"
if [[ -n "${PADARIA_TEMPO_URL:-}" ]]; then
  relay_achado=false
  for _ in $(seq 1 30); do
    if curl -fsS --max-time 2 "${PADARIA_TEMPO_URL}/api/traces/${trace_venda}" 2>/dev/null |
      jq -e '[(.batches // .resourceSpans)[]?
               | ((.resource.attributes[]? | select(.key == "service.name") | .value.stringValue) // "") as $svc
               | .scopeSpans[]?.spans[]? | . + {servico: $svc}] as $spans
             | any($spans[]; .servico == "padaria-tarefas" and .name == "outbox kafka padaria.vendas" and
                 (.parentSpanId as $pai | any($spans[]; .servico == "padaria-web" and .name == "HTTP POST" and .spanId == $pai)))' >/dev/null; then
      relay_achado=true
      break
    fi
    sleep 1
  done
  esperar "Tempo: relay da outbox no mesmo trace, filho do POST da venda" true "$relay_achado"
fi
esperar "outbox entregue" 0 "$(json "${adm}" /painel '.dados.outbox.pendentes')"
emails="$(curl -s "${mailpit}/search?query=to:${cliente_email}" | jq -r '[.messages[].Subject] | sort | join("|")')"
esperar "e-mails ao cliente no Mailpit" \
  "Encomenda #${enc} confirmada|Lembrete: retirada da encomenda #${enc}|Sua encomenda #${enc} está pronta" "${emails}"
esperar "excluir produto do PDV" 303 "$(codigo "${adm}" POST "/produtos/${produto}/excluir")"
esperar "excluir produto da promoção" 303 "$(codigo "${adm}" POST "/produtos/${promo_produto}/excluir")"

echo "== limpeza e logout"
esperar "excluir atendente" "303 /usuarios?msg=excluido" "$(req "${adm}" POST "/usuarios/${uid}/excluir")"
esperar "sessão do excluído deixa de valer" 303 "$(codigo "${atd}" GET /produtos)"
esperar "logout" "303 /login" "$(req "${adm}" POST /logout)"
esperar "sessão encerrada" 303 "$(codigo "${adm}" GET /produtos)"
esperar "rota inexistente" 404 "$(codigo "${adm}" GET /nada)"

if [[ "${falhas}" -ne 0 ]]; then
  echo "--- log do servidor ---"; cat "${log}"
  echo "--- log do worker ---"; cat "${tmp}/worker.log" 2>/dev/null || true
  echo "--- log das tarefas ---"; cat "${tmp}/tarefas.log" 2>/dev/null || true
  exit 1
fi
echo "smoke: todas as verificações passaram"
