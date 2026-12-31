# Spec 010 — Consulta interna de producto y ajuste de stock para pedidos por WhatsApp

## Contexto y objetivo

`catalog-api` es la fuente de verdad de productos, precios actuales y stock. En el flujo
de pedidos por WhatsApp que inicia `fes-order-api`, este servicio necesita dos capacidades
nuevas: exponer una consulta interna de producto para que `fes-order-api` valide
pertenencia al vendedor, nombre, precio, moneda, stock y etapa al crear o editar pedidos,
y mantener el stock cuando el vendedor da de alta, da de baja o cambia la cantidad de
ítems de un pedido. El objetivo es que el pedido use siempre los datos vigentes del
catálogo y que el stock siga siendo exacto antes, durante y después de una edición,
reutilizando la topología RabbitMQ ya existente y sin ampliar el dominio de este servicio
hacia pedidos, pagos, notificaciones o interfaz. Todo el contrato HTTP existente bajo
`/catalog`, las lecturas públicas, la configuración, los health checks y las métricas
deben seguir funcionando igual.

## Usuarios / actores

- **`fes-order-api`**: consume la consulta interna de producto al crear o editar pedidos,
  publica los ajustes de stock en forma de delta cuando el vendedor edita los ítems y
  consume los resultados de esos ajustes; no forma parte de esta implementación.
- **`fes-catalog-api`**: dueño de productos, precios y stock; expone la consulta interna,
  ajusta el stock por diferencia y publica los resultados de stock.
- **Vendedor**: edita los ítems de un pedido y espera que el stock disponible refleje las
  unidades agregadas, incrementadas, reducidas y quitadas.
- **Comprador**: espera que no se le venda stock inexistente y que el stock reservado se
  mantenga correcto.
- **`fes-infra`**: define la topología existente de RabbitMQ y las variables de entorno; no
  implementa la lógica de catálogo.
- **Operación/Infra**: mantiene health checks, métricas y variables de entorno usadas por
  Kubernetes.

## Historias de usuario

- H1: Como `fes-order-api` quiero consultar un producto con su vendedor para validar
  pertenencia, nombre, precio, moneda, stock y etapa al crear o editar un pedido.
- H2: Como `fes-order-api` quiero recibir el stock nulo cuando no está configurado para
  poder omitir la validación de stock.
- H3: Como `fes-order-api` quiero consultar también productos en borrador o no publicados,
  con su etapa, para decidir yo mismo si los acepta en el pedido.
- H4: Como comprador quiero que el stock refleje las unidades agregadas o incrementadas al
  editar un pedido para no comprar stock inexistente.
- H5: Como comprador quiero que el stock refleje las unidades quitadas o reducidas al
  editar un pedido para que vuelvan a estar disponibles.
- H6: Como operador quiero que las reentregas de los ajustes de edición no apliquen dos
  veces el mismo cambio de stock aunque compartan el mismo pedido.
- H7: Como `fes-order-api` quiero recibir un resultado claro de cada ajuste de edición,
  incluso cuando solo se aplica una parte, para confirmar o revertir la edición.
- H8: Como responsable del catálogo quiero conservar `/catalog`, las lecturas públicas, la
  gestión de productos y categorías, la configuración, los health checks y las métricas.

## Requisitos funcionales (criterios de aceptación en EARS)

- RF-1: EL SISTEMA expondrá la consulta interna `GET
  /catalog/products/{productId}?ownerAccountId=` para que `fes-order-api` valide la
  pertenencia al vendedor, el nombre, el precio, la moneda, el stock y la etapa de un
  producto.
- RF-2: CUANDO se invoque la consulta interna con `productId` y `ownerAccountId` válidos y
  el producto exista, pertenezca a esa cuenta y no esté eliminado lógicamente, EL SISTEMA
  devolverá el producto con `id`, `ownerAccountId`, `name`, `price`, `currency`, `stock` y
  `stage`.
- RF-3: CUANDO el producto consultado no tenga stock configurado, EL SISTEMA devolverá
  `stock` nulo en la consulta interna.
- RF-4: SI `productId` no tiene un formato de identificador válido o `ownerAccountId`
  llega ausente o con formato inválido, ENTONCES EL SISTEMA rechazará la solicitud como
  inválida sin exponer datos del producto.
- RF-5: SI la consulta interna apunta a un producto inexistente, eliminado lógicamente o
  que pertenece a otra cuenta, ENTONCES EL SISTEMA responderá que el producto no existe
  sin exponer datos del producto.
- RF-6: CUANDO la consulta interna apunte a un producto existente, no eliminado y de la
  cuenta indicada que esté en borrador o no publicado, EL SISTEMA devolverá el producto
  con su `stage`; `fes-order-api` decidirá si acepta esa etapa.
- RF-7: EL SISTEMA no modificará el estado ni el stock del producto a causa de la consulta
  interna y devolverá los valores vigentes de nombre, precio, moneda, stock y etapa sin
  recalcularlos ni convertirlos.
- RF-8: EL SISTEMA procesará las altas y bajas de ítems derivadas de la edición de un
  pedido a través de la topología RabbitMQ existente, sin declarar exchanges, colas,
  bindings, routing keys, TTL ni DLQ nuevos, conservando sin cambios el flujo actual de
  `order.placed` y el de liberación por pago.
- RF-9: EL SISTEMA recibirá cada ajuste de edición como un único comando delta con un
  `commandId` único por edición por la cola existente `stock.release`, distinguible del
  comando de liberación por pago existente, sin crear topología nueva.
- RF-10: CUANDO reciba un ajuste con delta positivo para una alta o un incremento de
  cantidad de un ítem de un pedido, EL SISTEMA apartará del stock disponible la cantidad
  añadida.
- RF-11: CUANDO reciba un ajuste con delta negativo para una baja o un decremento de
  cantidad de un ítem de un pedido, EL SISTEMA devolverá al stock disponible la cantidad
  quitada.
- RF-12: CUANDO reciba de nuevo un ajuste cuyo `commandId` ya fue procesado, EL SISTEMA no
  volverá a modificar el stock y publicará el resultado almacenado que corresponda.
- RF-13: CUANDO procese ajustes concurrentes sobre el mismo producto, EL SISTEMA no
  permitirá sobreventa ni stock negativo.
- RF-14: EL SISTEMA no reducirá el stock de ningún producto por debajo de cero en ningún
  ajuste.
- RF-15: SI la cantidad total de un delta positivo supera el stock disponible, ENTONCES EL
  SISTEMA rechazará solo ese aumento con el motivo `OUT_OF_STOCK`, aplicará igualmente las
  bajas liberadas y los aumentos que sí se puedan cubrir, y publicará el resultado del
  ajuste con el rechazo y lo aplicado.
- RF-16: SI un delta positivo referencia un producto inexistente, ENTONCES EL SISTEMA
  rechazará solo ese aumento con el motivo `PRODUCT_NOT_FOUND`, aplicará igualmente las
  bajas liberadas y los aumentos que sí se puedan cubrir, y publicará el resultado del
  ajuste.
- RF-17: SI un delta positivo referencia un producto no publicado o eliminado lógicamente,
  ENTONCES EL SISTEMA rechazará solo ese aumento con el motivo `PRODUCT_NOT_AVAILABLE`,
  aplicará igualmente las bajas liberadas y los aumentos que sí se puedan cubrir, y
  publicará el resultado del ajuste.
- RF-18: SI algún delta de un ajuste no es un entero distinto de cero, o la suma de deltas
  repetidos de un mismo producto desborda el rango de cantidad válido, ENTONCES EL SISTEMA
  rechazará el ajuste completo con el motivo `INVALID_QUANTITY` sin modificar stock.
- RF-19: SI el comando de ajuste no trae un `commandId` o un `orderId` utilizable, ENTONCES
  EL SISTEMA no confirmará la recepción mientras queden reintentos y, agotados los 5
  intentos, lo enviará a la cola de descarte existente y confirmará la recepción sin
  publicar resultado.
- RF-20: SI el comando de ajuste trae `commandId` y `orderId` utilizables pero ítems no
  utilizables, ENTONCES EL SISTEMA rechazará el ajuste completo con el motivo
  `INVALID_ORDER`, no modificará stock y publicará `stock.rejected` con el `commandId`, el
  `orderId` y ese motivo.
- RF-21: EL SISTEMA sumará los deltas repetidos del mismo producto antes de verificar la
  disponibilidad y ajustar el stock, y tratará un delta neto cero como una operación sin
  cambios de stock.
- RF-22: EL SISTEMA aplicará primero las bajas liberadas y luego los aumentos en orden
  determinista de producto, de modo que el resultado de un ajuste parcial refleje de forma
  determinista qué deltas se aplicaron y cuáles se rechazaron con su motivo.
- RF-23: CUANDO todos los deltas de un ajuste se apliquen, EL SISTEMA publicará
  `stock.reserved` en el exchange `stock` con la routing key `stock.reserved` para que
  llegue a `order.stock-results` con el `commandId`, el `orderId` y los deltas aplicados.
- RF-24: CUANDO un ajuste se aplique solo parcialmente, EL SISTEMA publicará
  `stock.rejected` en el exchange `stock` con la routing key `stock.rejected` para que
  llegue a `order.stock-results` con el `commandId`, el `orderId`, los deltas aplicados y
  los deltas rechazados con su motivo.
- RF-25: CUANDO un ajuste se rechace completo por validación, EL SISTEMA publicará
  `stock.rejected` en el exchange `stock` con la routing key `stock.rejected` para que
  llegue a `order.stock-results` con el `commandId`, el `orderId` y el motivo aplicable.
- RF-26: EL SISTEMA tratará el stock nulo como ilimitado, de modo que los deltas positivos
  sobre un producto con stock nulo se confirmarán sin reducir stock y los deltas negativos
  no modificarán su stock.
- RF-27: SI el ajuste o su registro no pueden confirmarse por una falla transitoria,
  ENTONCES EL SISTEMA no confirmará la recepción mientras queden reintentos y, agotados
  los 5 intentos, lo enviará a la cola de descarte existente y confirmará la recepción.
- RF-28: EL SISTEMA no publicará un resultado de éxito de un ajuste hasta que el cambio de
  stock y su registro hayan quedado confirmados.
- RF-29: EL SISTEMA mantendrá la idempotencia de las reservas iniciales por `orderId`, la
  de las liberaciones por `orderId` sin alterar el comportamiento ya acordado en las specs
  004 y 005, y no marcará la reserva del pedido como liberada por aplicar un ajuste de
  edición.
- RF-30: EL SISTEMA solo modificará stock de productos de su base de catálogo y no leerá
  ni escribirá datos de pedidos, pagos ni panel.
- RF-31: EL SISTEMA conservará sin cambios `/catalog`, los endpoints de gestión de
  productos y categorías, la publicación y despublicación, `publish-catalog`, las lecturas
  públicas de publicaciones e imágenes y el filtro por vendedor.
- RF-32: EL SISTEMA conservará los endpoints de Actuator, health checks y métricas usados
  por Kubernetes.
- RF-33: EL SISTEMA conservará las variables de entorno existentes y no introducirá
  secretos ni configuración nueva.
- RF-34: EL SISTEMA no expondrá otros endpoints HTTP nuevos aparte de la consulta interna
  de producto ni rutas del panel, interfaz o proxy autenticado.
- RF-35: EL SISTEMA no usará Kafka ni añadirá dependencias de broker distintas de
  RabbitMQ.
- RF-36: EL SISTEMA no incorporará estados, timeline, totales, permisos, direcciones ni
  notificaciones propios de pedidos.

## Requisitos no funcionales

- NFR-1: EL SISTEMA persistirá sus datos únicamente en la base `catalog` y no leerá ni
  escribirá tablas de `orders`, `payments` ni `panel`.
- NFR-2: EL SISTEMA usará RabbitMQ como única mensajería para estos ajustes y no
  incorporará Kafka ni nuevas dependencias de broker.
- NFR-3: EL SISTEMA no declarará exchanges, colas, bindings, routing keys, TTL ni DLQ; esa
  topología pertenece a `fes-infra`.
- NFR-4: EL SISTEMA mantendrá el contrato HTTP existente bajo `/catalog` sin cambios de
  comportamiento para el panel ni para la tienda pública, salvo la nueva consulta interna.
- NFR-5: EL SISTEMA mantendrá compatibilidad con las variables de entorno ya usadas por
  Kubernetes, incluidas las `RABBITMQ_*`, y no introducirá secretos nuevos.
- NFR-6: Los nombres y la documentación técnica quedarán en inglés; los mensajes visibles
  al usuario quedarán en español.
- NFR-7: El cambio de stock, el resultado del ajuste y la idempotencia por `commandId`
  serán consistentes entre sí también ante fallos y reentregas.
- NFR-8: Los ajustes aplicados, rechazados, parciales y los mensajes descartados quedarán
  observables para operación.
- NFR-9: La consulta interna no requerirá sesión de usuario y se mantendrá en el ámbito
  interno del servicio sin exponer datos fuera del contrato indicado.
- NFR-10: Un ajuste parcial se ejecutará de forma atómica como resultado determinista: las
  bajas y los aumentos aplicables quedan confirmados junto con su registro, y los
  rechazados quedan registrados en el mismo resultado sin compensación posterior.

## Casos límite

- Consulta interna de un producto publicado con stock configurado: devuelve `id`,
  `ownerAccountId`, `name`, `price`, `currency`, `stock` y `stage` vigentes.
- Consulta interna de un producto con stock nulo: devuelve `stock` nulo.
- Consulta interna de un producto en borrador o no publicado de la cuenta indicada:
  devuelve el producto con su `stage`.
- Consulta interna con `productId` inexistente, eliminado lógicamente o de otra cuenta:
  responde que no existe sin exponer datos.
- Consulta interna con `productId` mal formado o `ownerAccountId` ausente o mal formado:
  se rechaza como inválida sin exponer datos.
- Consulta interna repetida: no modifica estado ni stock.
- Ajuste con delta positivo y stock suficiente: el stock disminuye en la cantidad añadida
  y se publica `stock.reserved` con `commandId` y `orderId`.
- Ajuste con delta negativo: el stock aumenta en la cantidad quitada y se publica el
  resultado del ajuste.
- Ajuste con altas y bajas: se aplican primero las bajas y luego los aumentos en orden
  determinista de producto.
- Ajuste con delta positivo sin stock suficiente: se rechaza solo ese aumento con
  `OUT_OF_STOCK`; las bajas y los aumentos que se puedan cubrir se aplican y se publica
  `stock.rejected` con lo aplicado y lo rechazado.
- Ajuste con delta positivo sobre producto inexistente: se rechaza solo ese aumento con
  `PRODUCT_NOT_FOUND`; el resto de deltas aplicables se aplica.
- Ajuste con delta positivo sobre producto en borrador, despublicado o eliminado
  lógicamente: se rechaza solo ese aumento con `PRODUCT_NOT_AVAILABLE`; el resto de deltas
  aplicables se aplica.
- Ajuste con delta negativo sobre producto inexistente: ese delta no se aplica y se
  informa en el resultado sin impedir los demás deltas.
- Ajuste con delta cero, no entero o con suma de repetidos que desborda: se rechaza el
  ajuste completo con `INVALID_QUANTITY` sin modificar stock.
- Ajuste con ítems repetidos del mismo producto: se suman los deltas antes de verificar
  disponibilidad y ajustar stock; un neto cero no modifica stock.
- Ajuste sobre producto con stock nulo: los positivos se confirman sin reducir stock y los
  negativos no modifican stock.
- Reentrega del mismo ajuste con el mismo `commandId`: no se modifica stock dos veces y se
  republica el resultado almacenado que corresponda.
- Reentrega de un ajuste parcial con el mismo `commandId`: se republica el mismo resultado
  determinista sin volver a aplicar deltas.
- Dos ajustes concurrentes sobre el mismo producto: no hay sobreventa y el stock no queda
  negativo.
- Ajuste con distinto `commandId` para el mismo pedido: se procesa como una nueva edición
  sin alterar la reserva inicial del pedido.
- Comando de ajuste sin `commandId` o sin `orderId` utilizable: no se confirma mientras
  queden reintentos y, agotados los 5 intentos, se envía a la cola de descarte existente y
  se confirma sin publicar resultado.
- Comando de ajuste con identificadores válidos pero ítems no utilizables: se rechaza con
  `INVALID_ORDER` y se confirma.
- Falla transitoria al ajustar stock, registrar el ajuste o publicar el resultado: no se
  confirma mientras queden reintentos y, agotados los 5 intentos, se envía a la cola de
  descarte existente y se confirma.
- Confirmación de stock con publicación de resultado fallida: la reentrega no duplica el
  ajuste y republica el resultado almacenado.

## Fuera de alcance

- La creación, persistencia, actualización, estados, timeline, totales, permisos y
  dirección de los pedidos (`fes-order-api`).
- La lógica de `fes-order-api` para calcular deltas, decidir qué etapa de producto acepta,
  confirmar o revertir la edición tras recibir el resultado de stock.
- La administración de direcciones de cuenta y `shop_specs` (`fes-account-api`).
- El envío de WhatsApp, plantillas y notificaciones (`fes-notifications-api`).
- Las rutas del panel, el proxy autenticado y la validación de sesión (`fes-panel-api`,
  `fes-account-api`).
- La interfaz del panel, la del storefront y la pantalla compartida del pedido
  (`fes-panel-web`, `fes-client-web`).
- Pagos, intentos de pago y analítica (`fes-payment-api`, `fes-analytics-api`).
- La topología RabbitMQ: exchanges, colas, bindings, routing keys, TTL, reintentos y DLQ
  (`fes-infra`).
- Kafka, el topic `orders.events`, `seller.notify` y cualquier workflow de negocio
  diferido.
- Cambios en `/catalog`, publicación, despublicación, `publish-catalog`, categorías,
  imágenes, lecturas públicas o filtro por vendedor más allá de la nueva consulta interna
  y del ajuste de stock descrito.
- Nuevos endpoints HTTP distintos de la consulta interna de producto.
- La lectura o escritura de tablas de `orders`, `payments` o `panel`.
- La definición del esquema físico, las migraciones, las clases, los algoritmos y todo
  detalle técnico (pertenece al plan).

## Criterios de finalización

- Todos los RF con test automatizado en verde, incluida la consulta interna con stock
  configurado, nulo, en borrador y no publicado, los rechazos de la consulta por
  parámetros inválidos y por producto inexistente, eliminado o de otra cuenta, las altas y
  bajas por delta, los motivos de rechazo, el ajuste parcial determinista, el stock nulo
  ilimitado, la suma de deltas repetidos, la idempotencia por `commandId`, la ausencia de
  sobreventa bajo concurrencia, los reintentos y la cola de descarte existente.
- `./mvnw verify` en verde, incluido Checkstyle.
- Demo manual con la topología de `fes-infra`: consultar un producto existente con su
  `ownerAccountId` y verificar `id`, `ownerAccountId`, `name`, `price`, `currency`, `stock`
  y `stage`; consultar un producto sin stock y verificar `stock` nulo; consultar un
  producto en borrador y verificar que devuelve su `stage`; consultar un producto de otra
  cuenta y verificar que no se expone.
- Demo manual: publicar un ajuste delta positivo y verificar que el stock baja y llega
  `stock.reserved` a `order.stock-results` con `commandId`/`orderId`; publicar un ajuste
  delta negativo y verificar que el stock sube y el resultado llega con
  `commandId`/`orderId`; reentregar el mismo ajuste y verificar que el stock no se mueve
  dos veces; forzar un aumento sin stock suficiente junto con una baja y verificar que la
  baja se aplica, el aumento se rechaza con `OUT_OF_STOCK` y el resultado refleja ambos.
- Demo manual: publicar un ajuste concurrente y verificar que no hay sobreventa ni stock
  negativo; enviar un mensaje sin `orderId` o `commandId` y verificar que agota los 5
  intentos y se envía a la cola de descarte existente sin publicar resultado.
- `/catalog`, la gestión de productos y categorías, las lecturas públicas de publicaciones e
  imágenes, el filtro por vendedor y los endpoints de Actuator responden igual que antes
  del cambio.

## Decisiones resueltas

- ~~¿Cómo debe representarse y procesarse un ajuste de ítems por edición de pedido sobre
  las colas existentes (delta o lista completa, y con qué identidad de comando), sabiendo
  que hoy la reserva y la liberación se anclan al `orderId` y una segunda reserva del
  mismo `orderId` no vuelve a apartar stock ni una liberación parcial marca toda la reserva
  como liberada?~~ Viaja como delta: los deltas positivos reservan altas y diferencias
  positivas y los negativos liberan bajas y diferencias negativas, con un `commandId`
  único por edición e idempotencia por `commandId`. El flujo actual de `order.placed` sigue
  igual y se reutilizan las colas/mensajes existentes sin crear topología nueva,
  respetando los exchanges `orders`/`stock` y las colas `stock.reserve`, `stock.release` y
  `order.stock-results` existentes.
- ~~Si un ajuste de edición no puede cubrir el stock adicional o algún producto agregado no
  existe o no está disponible, ¿debe rechazarse todo el ajuste dejando el stock igual que
  antes de la edición, o deben aplicarse igualmente las bajas ya liberadas?~~ No es todo o
  nada: se aplican igualmente las bajas/liberaciones ya solicitadas y los aumentos que se
  puedan cubrir, y se rechazan solo las altas que no se puedan cubrir con su motivo. Las
  bajas se aplican primero y los aumentos después en orden determinista de producto, de
  modo que el resultado refleja de forma determinista lo aplicado y lo rechazado y todo
  queda consistente en una única confirmación.
- ~~¿La consulta `GET /catalog/products/{productId}?ownerAccountId=` debe filtrar por
  pertenencia a la cuenta (respondiendo not found si el producto es de otro vendedor, está
  eliminado o no existe) o devolver el producto con su `ownerAccountId` para que
  `fes-order-api` haga la comparación, y qué debe responder para productos en borrador o
  no publicados?~~ Filtra por `ownerAccountId` y productos no eliminados, y responde 404
  si el producto no existe, fue eliminado lógicamente o pertenece a otro vendedor. Para un
  producto de la cuenta en borrador o no publicado devuelve el producto con su `stage`;
  `fes-order-api` decide si acepta esa etapa.
- ~~¿Qué eventos de resultado debe publicar `catalog-api` tras una baja de ítems o tras un
  ajuste combinado de altas y bajas: ninguno como la liberación actual, o un
  `stock.reserved`/`stock.rejected` por el ajuste completo?~~ Publica `stock.reserved` o
  `stock.rejected` en `order.stock-results` para el ajuste completo con `commandId` y
  `orderId`, permitiendo que `fes-order-api` confirme o revierta la edición. En ajustes
  parciales el resultado representa de forma determinista el rechazo de las altas y la
  aplicación de las bajas.
- Se mantiene el comportamiento de las specs 004 y 005 para la reserva inicial y la
  liberación por pago: idempotencia por `orderId` y sin cambios en sus contratos ni
  resultados; los ajustes de edición usan su propio `commandId` y no marcan la reserva del
  pedido como liberada.
- El stock nulo se sigue tratando como ilimitado y las cantidades se agrupan por producto
  antes de verificar disponibilidad.

## Dudas abiertas

- Ninguna. Todas las dudas de esta iteración quedaron resueltas en «Decisiones resueltas».
