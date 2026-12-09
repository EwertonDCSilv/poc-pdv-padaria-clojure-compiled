# Capturas de demonstração

Capturas reais do ambiente local da POC, feitas no Chrome com a conta de
demonstração. As imagens não incluem senha preenchida nem token de sessão.

- Os nomes, categorias e preços dos cinco produtos foram conferidos contra o
  [seed público do banco](../../db/init.sql).
- Os clientes e endereços mostrados foram conferidos contra as listas fixas
  de dados fictícios do [simulador de pedidos](../../src/padaria/ifood.clj).
- Os itens e preços do pedido detalhado também correspondem ao seed. Totais,
  horários, identificadores e saldos são resultados da execução local de testes.

As páginas foram capturadas por navegação normal, com dados entregues pelo
backend.

As telas do painel, do caixa, da venda PIX, dos relatórios e das encomendas
foram capturadas depois de um dia de demonstração lançado pela própria
aplicação, por HTTP: abertura de caixa com fundo de R$ 150,00, sete vendas
nas quatro formas de pagamento, um suprimento, duas encomendas para o dia
seguinte e três pedidos simulados. Os clientes das encomendas (Mariana Souza
e Carlos Lima) são fictícios. Antes das capturas, as encomendas de teste do
`make smoke` que ainda estavam abertas foram marcadas como entregues, para não
aparecer na agenda. Cancelamentos, perdas e parte dos totais dos relatórios
vêm das execuções locais do `make smoke`.

| Arquivo | Tela |
|---|---|
| `login.png` | Login com os campos vazios |
| `produtos.png` | Catálogo e resumo de estoque |
| `pedidos.png` | Pedidos de demonstração com filtro RECEBIDO |
| `pedido-detalhe.png` | Pedido confirmado, itens e ações disponíveis |
| `produtos-mobile.png` | Catálogo no celular |
| `painel.png` | Painel do dia: vendas, caixa, encomendas, reposição e integrações |
| `caixa.png` | Caixa (PDV): catálogo, venda atual, últimas vendas e conferência |
| `venda-pix.png` | Venda PIX pendente com QR Code e "copia e cola" |
| `relatorios.png` | Relatórios do período com gráficos e exportação CSV |
| `encomendas.png` | Agenda de encomendas com filtros por status |

O viewport desktop é 1440 × 1000 e o mobile é 390 × 844. As capturas incluem
a página inteira, por isso a altura de alguns arquivos é maior que a janela.
