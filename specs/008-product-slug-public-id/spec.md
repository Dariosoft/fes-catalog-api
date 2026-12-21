# Spec 008 — Slug y public_id de producto

## Contexto y objetivo

`catalog-api` es la fuente de verdad de productos, precios, stock e imágenes, y expone
las lecturas públicas de la tienda y las operaciones de gestión del panel. Hasta ahora
las publicaciones se resuelven con el UUID interno del producto, por lo que los enlaces
públicos quedan atados a un identificador técnico y no son legibles. Este corte agrega
dos datos propios de cada producto gestionados por este servicio: un `public_id` estable
y único de 12 caracteres base62 que identifica públicamente al producto sin exponer su
UUID, y un `slug` decorativo derivado del nombre que mejora la legibilidad de la URL.
Ambos existen para todos los productos, incluidos los ya persistidos mediante una
migración con backfill. La lectura pública de detalle acepta tanto `{publicId}` como
`{slug}-{publicId}`, resuelve siempre por `public_id` e ignora el slug recibido para
localizar el producto, de modo que renombrar un producto no rompe enlaces anteriores:
el enlace viejo sigue resolviendo y devuelve el slug actual para que el cliente redirija.
El listado público y el detalle exponen `slug` y `publicId`; el detalle conserva
`sellerAccountId`; el filtro `sellerAccountId` y los endpoints de gestión se mantienen.
El backend no conoce ni necesita el slug de tienda ni arma URLs canónicas con tienda.

## Usuarios / actores

- **Vendedor**: persona con sesión que, a través del panel, crea y renombra sus productos
  y necesita enlaces públicos estables aunque cambie el nombre.
- **`fes-panel-api`**: frontera autenticada que reenvía las operaciones de gestión de
  productos; es cliente directo de este servicio.
- **`fes-panel-web`**: aplicación del panel que podrá mostrar o construir enlaces con los
  datos públicos; no forma parte de esta implementación.
- **Visitante de la tienda**: persona sin sesión que abre enlaces públicos de
  publicaciones por su `public_id` o por `{slug}-{publicId}`.
- **`fes-client-web`**: storefront que arma las URLs canónicas con o sin slug de tienda y
  redirige al slug actual cuando el enlace usado estaba desactualizado; no forma parte de
  esta implementación.
- **`fes-account-api`**: servicio dueño del slug de tienda; queda fuera de este cambio.
- **Operación/Infra**: mantiene rutas, health checks, métricas y variables de entorno; no
  gestiona el contenido del catálogo.

## Historias de usuario

- H1: Como vendedor quiero que cada producto tenga un identificador público legible y
  estable para compartir enlaces que no expongan su UUID.
- H2: Como vendedor quiero que el enlace público incluya un slug derivado del nombre para
  que sea reconocible en la URL.
- H3: Como vendedor quiero que renombrar un producto actualice su slug sin romper los
  enlaces ya compartidos.
- H4: Como vendedor quiero seguir gestionando mis productos con los mismos endpoints y
  UUID internos para no alterar el panel.
- H5: Como visitante quiero abrir una publicación usando su `publicId` o su
  `{slug}-{publicId}` para llegar al detalle correcto.
- H6: Como visitante quiero que un enlace con un slug viejo siga funcionando y me lleve
  al producto actual.
- H7: Como visitante quiero ver en el listado público y en el detalle el `slug` y el
  `publicId` del producto para poder compartir o reconstruir el enlace.
- H8: Como responsable del storefront quiero que el detalle conserve `sellerAccountId`
  para poder armar la URL con el slug de tienda fuera de este servicio.
- H9: Como responsable del servicio quiero migrar los productos existentes con sus
  nuevos identificadores sin perder datos ni romper la administración del catálogo.
- H10: Como responsable del servicio quiero conservar `/catalog`, la configuración
  actual, Actuator y el comportamiento del filtro por vendedor.

## Requisitos funcionales (criterios de aceptación en EARS)

- RF-1: EL SISTEMA persistirá un `public_id` de 12 caracteres base62 (`0-9`, `A-Z`,
  `a-z`) para cada producto.
- RF-2: EL SISTEMA mantendrá `public_id` único globalmente entre todos los productos,
  incluidos los de distintas cuentas y los existentes migrados.
- RF-3: CUANDO se cree un producto, EL SISTEMA generará su `public_id` antes de
  persistirlo.
- RF-4: SI un `public_id` generado colisiona con uno ya existente, ENTONCES EL SISTEMA
  generará otro hasta obtener uno libre y persistirá el producto con ese valor.
- RF-5: EL SISTEMA mantendrá `public_id` inmutable durante toda la vida del producto.
- RF-6: EL SISTEMA derivará el `slug` del nombre del producto al crearlo.
- RF-7: EL SISTEMA generará el `slug` en minúsculas, sin acentos, usando solo letras
  ASCII, dígitos y guiones simples como separadores, sin guiones al inicio ni al final.
- RF-8: SI el nombre del producto no produce caracteres válidos para el `slug`, ENTONCES
  EL SISTEMA asignará un `slug` no vacío de respaldo.
- RF-9: CUANDO cambie el nombre de un producto, EL SISTEMA regenerará su `slug` a partir
  del nuevo nombre.
- RF-10: CUANDO se actualice un producto sin cambiar su nombre, EL SISTEMA conservará su
  `slug` actual.
- RF-11: EL SISTEMA permitirá que varios productos compartan el mismo `slug` sin
  tratarlo como error.
- RF-12: CUANDO se cree un producto mediante los endpoints de gestión o mediante
  `publish-catalog`, EL SISTEMA le asignará `public_id` y `slug`.
- RF-13: EL SISTEMA conservará el `public_id` de un producto al publicarlo,
  despublicarlo, editarlo o eliminarlo lógicamente.
- RF-14: EL SISTEMA migrará todos los productos existentes asignándoles un `public_id`
  único y un `slug` derivado de su nombre actual.
- RF-15: EL SISTEMA conservará sin pérdida el resto de los datos de los productos
  existentes tras la migración, incluidos etapa, visibilidad, precio, moneda, stock,
  descripción, categoría y relaciones con imágenes.
- RF-16: CUANDO se invoque `GET /catalog/publication/{ref}` con `{publicId}`, EL SISTEMA
  resolverá la publicación pública por su `public_id`.
- RF-17: CUANDO se invoque `GET /catalog/publication/{ref}` con `{slug}-{publicId}`, EL
  SISTEMA ignorará el `slug` recibido y resolverá la publicación por el `public_id`
  final.
- RF-18: CUANDO se resuelva una publicación por `{slug}-{publicId}`, EL SISTEMA
  devolverá en la respuesta el `slug` actual del producto.
- RF-19: SI el `ref` recibido corresponde a un formato UUID, ENTONCES EL SISTEMA
  responderá `404`.
- RF-20: SI el `ref` recibido no tiene un formato válido de `{slug}-{publicId}` ni de
  `{publicId}`, ENTONCES EL SISTEMA responderá `404`.
- RF-21: SI el `public_id` recibido no corresponde a una publicación pública visible,
  ENTONCES EL SISTEMA responderá `404`.
- RF-22: EL SISTEMA aplicará a la resolución por `public_id` las mismas reglas de
  visibilidad pública que rigen el detalle actual: publicada, no eliminada lógicamente,
  con cuenta dueña y con stock desconocido o mayor que cero.
- RF-23: EL SISTEMA incluirá `slug` y `publicId` en cada elemento de `items` del listado
  `GET /catalog/publication`.
- RF-24: EL SISTEMA incluirá `slug` y `publicId` en la respuesta de detalle
  `GET /catalog/publication/{ref}`.
- RF-25: EL SISTEMA conservará `sellerAccountId` en la respuesta de detalle.
- RF-26: EL SISTEMA conservará los demás campos y comportamientos del listado y del
  detalle públicos sin cambios salvo la incorporación de `slug` y `publicId`.
- RF-27: EL SISTEMA conservará el filtro `sellerAccountId` del listado público
  `GET /catalog/publication`.
- RF-28: EL SISTEMA conservará los endpoints de gestión de productos y categorías,
  publicación, despublicación y `publish-catalog` con sus rutas, identificadores internos
  UUID y comportamiento actuales.
- RF-29: EL SISTEMA resolverá los enlaces antiguos que conserven un `slug` desactualizado
  siempre que el `publicId` siga existiendo y la publicación sea visible, devolviendo el
  `slug` actual.
- RF-30: EL SISTEMA no requerirá conocer ni recibir el `slug` de la tienda para resolver
  una publicación.
- RF-31: EL SISTEMA no modificará el estado de productos, categorías ni reservas a causa
  de las lecturas públicas.
- RF-32: EL SISTEMA conservará los endpoints de Actuator, health checks y métricas
  usados por Kubernetes.
- RF-33: EL SISTEMA conservará `/catalog` y la configuración actual, sin secretos ni
  variables de entorno nuevas.
- RF-34: EL SISTEMA no expondrá rutas del panel, interfaz, proxy autenticado ni
  redirecciones HTTP en este servicio.

## Requisitos no funcionales

- NFR-1: EL SISTEMA persistirá `public_id` y `slug` únicamente en la base `catalog` y no
  leerá ni escribirá tablas de otros dominios.
- NFR-2: Los mensajes visibles al usuario estarán en español y el contrato, los nombres
  y la documentación técnica en inglés.
- NFR-3: EL SISTEMA conservará las rutas, health checks y métricas que usa Kubernetes.
- NFR-4: EL SISTEMA no requerirá configuración, credenciales ni dependencias nuevas.
- NFR-5: La migración de datos será compatible con todos los productos existentes y no
  perderá información.
- NFR-6: La unicidad y el formato de `public_id` estarán garantizados también ante
  creaciones concurrentes.
- NFR-7: La resolución pública por `public_id` estará respaldada por un índice único.
- NFR-8: La derivación del `slug` será determinista: el mismo nombre producirá siempre el
  mismo `slug`.

## Casos límite

- Producto creado con nombre con mayúsculas, acentos, espacios o símbolos: el `slug`
  queda normalizado, sin acentos, en minúsculas y con guiones simples.
- Producto con nombre compuesto solo por símbolos que no dejan caracteres válidos para el
  slug: recibe un slug de respaldo no vacío.
- Dos productos distintos con el mismo nombre: comparten el mismo slug y cada uno tiene
  su propio `public_id` único.
- Varios productos renombrados al mismo nombre: comparten slug sin error.
- Producto renombrado: el `public_id` no cambia y el slug se regenera con el nuevo
  nombre.
- Producto actualizado sin cambiar el nombre: el slug no cambia.
- Enlace con slug viejo tras renombrar: resuelve por `public_id` y responde con el slug
  actual.
- Enlace que envía solo `{publicId}`: resuelve sin necesidad de slug.
- Enlace que envía `{slug}-{publicId}` con slug desactualizado o distinto: resuelve por
  el `public_id` final y lo ignora.
- Enlace cuyo `ref` es un UUID: responde `404`, aunque coincida parcialmente con
  caracteres del formato esperado.
- Enlace con `ref` vacío, demasiado corto, demasiado largo, con caracteres fuera de
  base62 o sin `public_id` válido: responde `404`.
- Enlace con `public_id` inexistente: responde `404`.
- Enlace con `public_id` de un producto borrador, despublicado, eliminado lógicamente,
  sin dueño o con stock cero: responde `404` según las reglas de visibilidad actuales.
- Colisión de `public_id` al crear: se reintenta hasta obtener uno libre.
- Creaciones concurrentes: no pueden persistir dos productos con el mismo `public_id`.
- Productos existentes en cualquier estado (borrador, publicado, eliminado lógicamente o
  sin dueño): reciben `public_id` y slug en la migración conservando su estado y datos.
- Producto creado por `publish-catalog`: recibe `public_id` y slug como cualquier alta.
- Listado público con filtro `sellerAccountId`: sigue filtrando y ordenando igual y cada
  elemento incluye `slug` y `publicId`.
- Detalle público: conserva `sellerAccountId`, `id` interno y el resto de campos, y suma
  `slug` y `publicId`.
- Endpoints de gestión usan UUID interno: siguen aceptando y devolviendo los mismos UUID
  que antes.

## Fuera de alcance

- El slug de tienda, su generación, unicidad o almacenamiento (`fes-account-api`).
- El armado de URLs canónicas con tienda (`/shop/{shopSlug}/publication/{slug}-{publicId}`)
  o sin tienda (`/publication/{slug}-{publicId}`) en el frontend (`fes-client-web`,
  `fes-panel-web`).
- La redirección al slug actual: la realiza el frontend; este servicio solo devuelve el
  slug actual en la respuesta.
- Los formularios del panel y las pantallas del storefront (`fes-panel-web`,
  `fes-client-web`).
- Aceptar UUID como identificador público o mantener compatibilidad con enlaces basados
  en UUID.
- Cambiar los endpoints de gestión, sus rutas o sus UUID internos.
- Exigir unicidad de `slug`, guardar historial de slugs o permitir editar el slug
  manualmente.
- Cambiar el formato del `public_id`, generarlos para entidades distintas de producto o
  exponerlos en endpoints de gestión no requeridos.
- Exponer rutas del panel, interfaz, proxy autenticado o redirecciones HTTP en este
  servicio.
- Eventos de RabbitMQ, caché, CDN o agregados de catálogo.
- La definición del esquema físico, migraciones, tablas, clases, paquetes y demás
  detalle técnico (pertenece al plan).

## Criterios de finalización

- Todos los RF con test automatizado en verde, incluidos generación y unicidad de
  `public_id`, reintento ante colisión, derivación y regeneración de `slug`, backfill de
  productos existentes, resolución de detalle por `{publicId}` y `{slug}-{publicId}`, y
  rechazo `404` de UUID, formatos inválidos y productos no visibles.
- `./mvnw verify` en verde, incluido Checkstyle.
- Demo manual: crear un producto y verificar `slug` y `publicId` en el listado y el
  detalle públicos; abrir el detalle con `{publicId}` y con `{slug}-{publicId}`;
  verificar que un UUID responde `404`; renombrar el producto, verificar que el slug
  cambia, que el enlace con el slug viejo sigue resolviendo por `public_id` y devuelve
  el slug actual, y que el `public_id` no cambió.
- Demo manual: verificar que un producto existente migrado conserva todos sus datos y
  tiene `public_id` único y slug derivado de su nombre.
- Demo manual: verificar que el listado público mantiene el filtro `sellerAccountId`, el
  detalle conserva `sellerAccountId` y los endpoints de gestión siguen operando con UUID.
- La lectura pública, el resto del contrato y los endpoints de Actuator responden igual
  que antes del cambio, salvo la incorporación de `slug` y `publicId` y la nueva
  resolución del detalle.

## Dudas abiertas

Ninguna.
