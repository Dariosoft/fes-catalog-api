# Spec 005 — Liberación de stock reservado por rechazo de pago

## Contexto y objetivo

La reserva de stock de la Fase 1 queda confirmada aunque el pago posterior se rechace. La Fase 3
cierra esa brecha: `catalog-api` debe consumir el comando `stock.release` que emite `order-api` al
cancelar un pedido, devolver las unidades reservadas a sus productos y marcar la reserva como
liberada, de forma idempotente y sin sobreventa.

## Usuarios / actores

- `order-api`, productor del comando `stock.release`.
- `infra`, que declara las colas y DLQ.
- Comprador y vendedor, que esperan que el stock vuelva a estar disponible.
- Equipo de operaciones, que monitorea reintentos y DLQ.

## Historias de usuario

- H1: Como negocio quiero que un pago rechazado devuelva el stock reservado.
- H2: Como operador quiero que reentregas del comando no devuelvan stock dos veces.
- H3: Como comprador quiero que el stock liberado vuelva a estar a la venta.

## Requisitos funcionales (criterios de aceptación en EARS)

- RF-1: EL SISTEMA consumirá la cola `stock.release` con ack manual.
- RF-2: CUANDO reciba un comando con `orderId` utilizable e ítems con `productId` y `quantity`, EL SISTEMA liberará la reserva de ese pedido.
- RF-3: CUANDO la reserva del pedido esté en estado `RESERVED`, EL SISTEMA sumará al stock disponible de cada producto la cantidad reservada del comando.
- RF-4: CUANDO la reserva del pedido ya esté en `RELEASED`, EL SISTEMA no modificará el stock y confirmará la recepción.
- RF-5: CUANDO la reserva del pedido esté en `REJECTED`, EL SISTEMA no modificará el stock y confirmará la recepción.
- RF-6: CUANDO libere una reserva, EL SISTEMA marcará la reserva como `RELEASED` con su `released_at`.
- RF-7: SI el stock de un producto es nulo, ENTONCES EL SISTEMA no modificará su stock y continuará la liberación.
- RF-8: SI un producto del comando no existe, ENTONCES EL SISTEMA no modificará ese producto, registrará el hecho y continuará la liberación.
- RF-9: SI el comando no trae un `orderId` utilizable, ENTONCES EL SISTEMA no confirmará la recepción mientras queden reintentos; agotados 5 intentos, lo enviará a `stock.release.dlq` y confirmará.
- RF-10: SI la liberación falla, ENTONCES EL SISTEMA no confirmará la recepción mientras queden reintentos; agotados 5 intentos, lo enviará a `stock.release.dlq` y confirmará.
- RF-11: EL SISTEMA no reducirá el stock por debajo de cero al liberar.
- RF-12: EL SISTEMA solo modificará stock de productos de su base de catálogo y no escribirá tablas de orders, payments ni panel.
- RF-13: EL SISTEMA conservará `/catalog`, la lectura pública de publicaciones, la lectura pública de imágenes, los health checks, las métricas y las variables de entorno existentes.
- RF-14: EL SISTEMA no introducirá Kafka ni declarará exchanges, colas, bindings, TTL ni DLQ.

## Requisitos no funcionales

- Idempotencia por `orderId`.
- Consistencia transaccional entre stock y estado de la reserva.
- Concurrencia segura con bloqueo de productos durante la liberación.
- Reintentos de 30 s con máximo 5 intentos y DLQ de 14 días.
- Observabilidad de liberaciones, productos faltantes y mensajes descartados.

## Casos límite

- Reentrega del mismo comando: no devuelve stock dos veces.
- Comando para una reserva rechazada: no toca stock.
- Comando para un pedido sin reserva registrada: registra el hecho, no falla y confirma.
- Producto con stock nulo (ilimitado): no se incrementa.
- Producto inexistente o eliminado: se omite y se continúa.
- Ítems repetidos del mismo producto: se suman antes de liberar.
- Ítem con cantidad no positiva: se ignora ese ítem.
- Fallo transitorio: reintenta y termina en DLQ tras 5 intentos.

## Fuera de alcance

- Procesar pagos o intentos.
- Decidir estados de pedido.
- Reservar stock de nuevos pedidos.
- Publicar resultados o eventos de liberación por Kafka.
- Declarar topología.
- Cambiar el contrato HTTP existente.

## Criterios de finalización

- Todos los RF con test automatizado en verde, `./mvnw verify` en verde y cobertura mínima del 90 %.
- Migración Flyway que agrega `RELEASED` y `released_at`.
- Demo: un `stock.release` devuelve el stock y marca la reserva; una reentrega no duplica; una reserva rechazada no se toca; un mensaje inválido agota 5 intentos y termina en DLQ.

## Dudas abiertas

Ninguna.

## Decisiones resueltas

- La liberación es idempotente por `orderId` y solo actúa sobre reservas `RESERVED`.
- Los productos con stock nulo o inexistentes se omiten sin bloquear la liberación.
- `catalog-api` no emite un evento de liberación; el pedido ya quedó `CANCELLED` en `order-api`.
