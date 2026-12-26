// Textos e formatos da interface. A API devolve só valores (status, formas
// de pagamento, tipos...); os rótulos em pt-BR ficam aqui.

export const TIMEZONE = 'America/Sao_Paulo';

const STATUS = {
  RECEIVED: 'RECEBIDO', CONFIRMED: 'CONFIRMADO', DISPATCHED: 'DESPACHADO', DELIVERED: 'ENTREGUE',
  CANCELLED: 'CANCELADA', SCHEDULED: 'AGENDADA', IN_PRODUCTION: 'EM PRODUÇÃO', READY: 'PRONTA',
  PAID: 'PAGA', PENDING: 'PENDENTE',
};

/** Rótulo do status; `order` usa o masculino (pedido cancelado). */
export function statusLabel(status, order = false) {
  if (order && status === 'CANCELLED') return 'CANCELADO';
  return STATUS[status] ?? String(status).replace('_', ' ');
}

export const PREORDER_GROUPS = { SCHEDULED: 'Agendadas', IN_PRODUCTION: 'Em produção', READY: 'Prontas', DELIVERED: 'Entregues', CANCELLED: 'Canceladas' };

export const PAYMENT_METHODS = { cash: 'Dinheiro', debit: 'Cartão de débito', credit: 'Cartão de crédito', pix: 'PIX' };

export const MOVEMENT_KINDS = { inbound: 'Entrada (compra ou produção)', loss: 'Perda (vencido, quebra)', adjustment: 'Ajuste de inventário (+/−)' };

export const LEDGER_KINDS = { inbound: 'entrada', loss: 'perda', adjustment: 'ajuste', sale: 'venda', reversal: 'estorno', order: 'pedido', cancellation: 'cancelamento' };

export const CASH_MOVEMENTS = { withdrawal: 'sangria', deposit: 'suprimento' };

export const PROMOTION_KINDS = { buy_x_pay_y: 'Leve X, pague Y', hours: 'Desconto por horário' };

export const ROLES = { clerk: 'atendente', admin: 'admin' };

export const TIMEZONES = {
  'America/Sao_Paulo': 'Brasília (SP, RJ, MG, Sul, GO, DF, BA…)', 'America/Manaus': 'Amazonas (AM)',
  'America/Cuiaba': 'Mato Grosso (MT)', 'America/Campo_Grande': 'Mato Grosso do Sul (MS)',
  'America/Porto_Velho': 'Rondônia (RO)', 'America/Boa_Vista': 'Roraima (RR)',
  'America/Rio_Branco': 'Acre (AC)', 'America/Noronha': 'Fernando de Noronha',
};

export const ORDER_ACTIONS = { confirm: 'Confirmar', dispatch: 'Despachar', deliver: 'Entregar', cancel: 'Cancelar' };

export const PREORDER_ACTIONS = { produce: 'Iniciar produção', ready: 'Marcar pronta', deliver: 'Entregar ao cliente', cancel: 'Cancelar' };

/** [valor, rótulo] para um <select>, na ordem que a API manda. */
export const choices = (values = [], labels = {}) => values.map(v => [v, labels[v] ?? v]);

// ------------------------------------------------------------ datas

/** "AAAA-MM-DD" de hoje no fuso da padaria. */
export function todayIso(now = new Date(), timeZone = TIMEZONE) {
  return new Intl.DateTimeFormat('en-CA', { timeZone }).format(now);
}

/** "AAAA-MM-DD" somado de `days` dias. */
export function addDays(iso, days) {
  const d = new Date(`${iso}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** "2026-12-10" -> "10/12/2026". */
export const dateBr = iso => (iso ? String(iso).slice(0, 10).split('-').reverse().join('/') : '');

/** "2026-12-10T14:30" (horário local da loja) -> "10/12/2026 14:30". */
export function localDateTime(local) {
  if (!local) return '';
  const [day, time = ''] = String(local).split('T');
  return `${dateBr(day)} ${time.slice(0, 5)}`.trim();
}

/** Data por extenso: "Sexta-feira, 25 de dezembro de 2026". */
export function longDate(iso) {
  const text = new Intl.DateTimeFormat('pt-BR', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${iso}T12:00:00Z`));
  return text[0].toUpperCase() + text.slice(1);
}

/** Nome do dia na agenda: Hoje, Amanhã, Ontem ou a data por extenso. */
export function dayLabel(day, today) {
  if (day === today) return 'Hoje';
  if (day === addDays(today, 1)) return 'Amanhã';
  if (day === addDays(today, -1)) return 'Ontem';
  return longDate(day);
}

// ------------------------------------------------------------ documentos e promoções

/** "11222333000181" -> "11.222.333/0001-81"; outro texto volta igual. */
export function formatCnpj(cnpj) {
  const d = String(cnpj ?? '').replace(/\D/g, '');
  if (d.length !== 14) return cnpj ?? '';
  return `${d.slice(0, 2)}.${d.slice(2, 5)}.${d.slice(5, 8)}/${d.slice(8, 12)}-${d.slice(12)}`;
}

/** "30.00" -> "30", "12.50" -> "12,5". */
export function shortPercent(value) {
  const t = String(value ?? '');
  return (t.includes('.') ? t.replace(/0+$/, '').replace(/\.$/, '') : t).replace('.', ',');
}

/** Texto curto da regra: "Leve 3, pague 2" ou "30% das 18h às 20h". */
export function describePromotion(p) {
  if (p.kind === 'buy_x_pay_y') return `Leve ${p.buy}, pague ${p.pay}`;
  return `${shortPercent(p.percent)}% das ${p.start_hour}h às ${p.end_hour}h`;
}
