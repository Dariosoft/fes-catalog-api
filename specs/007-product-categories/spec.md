# Spec 007 — Categorías de productos

## Contexto y objetivo

`catalog-api` ya es la fuente de verdad de productos, precios, stock e imágenes, y
expone las lecturas del panel y de la tienda pública. Hasta ahora los productos no
tienen ninguna forma de agruparse. Este corte agrega categorías propias de cada
vendedor y una relación opcional de cada producto con una de sus categorías: el
vendedor puede crear, listar, renombrar y eliminar sus categorías, puede asignar una
categoría existente o crear una al vuelo al dar de alta o editar un producto, y las
lecturas del panel y de la tienda pública muestran la categoría de cada producto
como `{ id, name } | null`. Al eliminar una categoría, los productos que la tenían
quedan sin categoría sin perder el resto de sus datos. El objetivo es que cada
vendedor organice su catálogo y que el catálogo público pueda mostrar la categoría
de cada publicación, manteniendo sin cambios `/catalog`, la configuración actual y
sin exponer rutas del panel ni interfaz.

## Usuarios / actores

- **Vendedor**: persona con sesión que, a través del panel, gestiona las categorías de
  su cuenta y asigna categorías a sus productos.
- **`fes-panel-api`**: frontera autenticada que fija el `ownerAccountId` y reenvía las
  operaciones de categorías y productos; es el cliente directo de este servicio.
- **`fes-panel-web`**: aplicación que muestra la gestión de categorías y el selector
  en el formulario de producto; no forma parte de esta implementación.
- **Visitante de la tienda**: persona sin sesión que consume el catálogo público y ve
  la categoría de cada publicación.
- **`fes-client-web`**: aplicación que agrupa y muestra la pill visual de categoría a
  partir de la categoría que expone la lectura pública; no forma parte de esta
  implementación.
- **Operación/Infra**: mantiene las rutas, health checks, métricas y variables de
  entorno; no gestiona el contenido del catálogo.

## Historias de usuario

- H1: Como vendedor quiero crear y listar las categorías de mi cuenta para organizar
  mis productos.
- H2: Como vendedor quiero renombrar una categoría para corregir o mejorar su nombre
  sin perder los productos que la usan.
- H3: Como vendedor quiero eliminar una categoría para dejar de usarla conservando
  mis productos, que quedan sin categoría.
- H4: Como vendedor quiero asignar una categoría existente a un producto al crearlo o
  editarlo para clasificarlo.
- H5: Como vendedor quiero escribir un nombre de categoría al crear o editar un
  producto y que se cree sola si no existe para no tener que darla de alta antes.
- H6: Como vendedor quiero que volver a crear o asignar una categoría con un nombre ya
  existente en mi cuenta reutilice la existente para no duplicar categorías.
- H7: Como vendedor quiero ver la categoría de cada uno de mis productos para saber
  cómo están clasificados.
- H8: Como visitante quiero ver la categoría de cada publicación para reconocer cómo
  está agrupada.
- H9: Como responsable del servicio quiero conservar `/catalog`, la configuración
  actual y los datos existentes sin introducir secretos ni variables nuevas.

## Requisitos funcionales (criterios de aceptación en EARS)

- RF-1: EL SISTEMA persistirá cada categoría con un identificador y un nombre,
  perteneciente a una única cuenta vendedora identificada por `ownerAccountId`.
- RF-2: EL SISTEMA mantendrá un nombre único por `ownerAccountId` ignorando
  mayúsculas de minúsculas.
- RF-3: CUANDO se consulte `GET /catalog/categories?ownerAccountId=...`, EL SISTEMA
  devolverá las categorías de esa cuenta con la forma `{ id, name }`.
- RF-4: SI la cuenta consultada no tiene categorías, ENTONCES EL SISTEMA devolverá
  una lista vacía sin error.
- RF-5: CUANDO se invoque `POST /catalog/categories?ownerAccountId=...` con un nombre
  que no existe en la cuenta, EL SISTEMA creará la categoría y la devolverá con la
  forma `{ id, name }`.
- RF-6: CUANDO se invoque `POST /catalog/categories?ownerAccountId=...` con un nombre
  que ya existe en la cuenta ignorando mayúsculas, EL SISTEMA reutilizará la
  categoría existente y la devolverá sin crear un duplicado.
- RF-7: CUANDO se invoque `PUT /catalog/categories/{id}?ownerAccountId=...` sobre una
  categoría de la cuenta, EL SISTEMA renombrará esa categoría y la devolverá con la
  forma `{ id, name }`.
- RF-8: CUANDO se invoque `DELETE /catalog/categories/{id}?ownerAccountId=...` sobre
  una categoría de la cuenta, EL SISTEMA eliminará la categoría.
- RF-9: CUANDO se elimine una categoría, EL SISTEMA dejará sin categoría a todos los
  productos que la tenían asociada.
- RF-10: CUANDO se elimine una categoría, EL SISTEMA conservará los productos
  afectados con su etapa, precio, moneda, stock, descripción e imágenes sin cambios.
- RF-11: SI se intenta renombrar o eliminar una categoría que no existe o que
  pertenece a otra cuenta, ENTONCES EL SISTEMA la tratará como inexistente.
- RF-12: SI `ownerAccountId` llega ausente o con un formato inválido en las rutas de
  categorías, ENTONCES EL SISTEMA rechazará la solicitud como inválida sin persistir
  cambios.
- RF-13: EL SISTEMA permitirá que cada producto tenga como máximo una categoría
  opcional perteneciente a la cuenta dueña del producto.
- RF-14: CUANDO se cree o actualice un producto mediante `POST`/`PUT
  /catalog/products` (multipart) con `categoryId`, EL SISTEMA asociará el producto a
  esa categoría de su cuenta.
- RF-15: DONDE se envíen a la vez `categoryId` y `categoryName` al crear o actualizar
  un producto, EL SISTEMA dará prioridad a `categoryId` e ignorará `categoryName`.
- RF-16: CUANDO se cree o actualice un producto con `categoryName` y no exista en la
  cuenta una categoría con ese nombre ignorando mayúsculas, EL SISTEMA creará la
  categoría para el vendedor y asociará el producto a ella.
- RF-17: CUANDO se cree o actualice un producto con `categoryName` y ya exista en la
  cuenta una categoría con ese nombre ignorando mayúsculas, EL SISTEMA asociará el
  producto a esa categoría existente sin crear duplicados.
- RF-18: CUANDO se cree o actualice un producto sin `categoryId` ni `categoryName`, EL
  SISTEMA dejará el producto sin categoría.
- RF-19: SI `categoryId` identifica a una categoría que no existe o que pertenece a
  otra cuenta al crear o actualizar un producto, ENTONCES EL SISTEMA guardará el
  producto sin categoría, sin informar del caso y con `category: null`.
- RF-20: SI se envía `categoryId` o `categoryName` en un producto sin
  `ownerAccountId`, ENTONCES EL SISTEMA rechazará la operación sin persistir cambios.
- RF-21: CUANDO se renombre una categoría, EL SISTEMA reflejará el nuevo nombre en
  todos los productos y lecturas que la exponen.
- RF-22: CUANDO se guarde un producto sin categoría, EL SISTEMA lo expondrá con
  `category: null` en sus lecturas.
- RF-23: EL SISTEMA incluirá en cada producto de `GET /catalog/products` el campo
  `category` con la forma `{ id, name }` cuando tenga categoría o `null` cuando no la
  tenga.
- RF-24: EL SISTEMA incluirá en cada elemento de `items` de `GET
  /catalog/publication` el campo `category` con la forma `{ id, name }` cuando tenga
  categoría o `null` cuando no la tenga.
- RF-25: EL SISTEMA incluirá en `GET /catalog/publication/{id}` el campo `category`
  con la forma `{ id, name }` cuando tenga categoría o `null` cuando no la tenga.
- RF-26: EL SISTEMA conservará sin cambios el resto de los campos y el comportamiento
  de `GET /catalog/products`, `GET /catalog/publication` y `GET
  /catalog/publication/{id}`.
- RF-27: EL SISTEMA conservará sin cambios las operaciones de alta, edición, borrado,
  publicación y despublicación de productos más allá de la categoría.
- RF-28: EL SISTEMA no modificará el estado de ningún producto ni categoría a causa de
  las lecturas del catálogo público o del panel.
- RF-29: EL SISTEMA conservará los endpoints de Actuator, health checks y métricas
  usados por Kubernetes.
- RF-30: EL SISTEMA conservará `/catalog` y la configuración actual, sin secretos ni
  variables de entorno nuevas.
- RF-31: EL SISTEMA no expondrá rutas del panel, interfaz ni proxy autenticado en este
  servicio.
- RF-32: SI se intenta renombrar una categoría a un nombre que ya existe en la misma
  cuenta ignorando mayúsculas, ENTONCES EL SISTEMA rechazará el renombrado, conservará
  el nombre actual y no modificará los productos asociados.
- RF-33: EL SISTEMA recortará los espacios exteriores del nombre de una categoría,
  rechazará nombres vacíos o compuestos solo por espacios y rechazará nombres de más
  de 30 caracteres al crear o renombrar una categoría.
- RF-34: SI `categoryName` llega vacío o compuesto solo por espacios al crear o
  actualizar un producto, ENTONCES EL SISTEMA lo tratará como ausencia de categoría.

## Requisitos no funcionales

- NFR-1: EL SISTEMA persistirá las categorías únicamente en la base `catalog` y no
  leerá ni escribirá tablas de otros dominios.
- NFR-2: Los mensajes visibles al usuario estarán en español y el contrato, los
  nombres y la documentación técnica en inglés.
- NFR-3: EL SISTEMA conservará las rutas, health checks y métricas que usa Kubernetes.
- NFR-4: Las rutas de categorías reutilizarán el contrato de identificador de cuenta
  ya usado por las rutas de productos, sin autenticación propia.
- NFR-5: EL SISTEMA mantendrá compatibilidad con los datos de productos existentes,
  que quedan sin categoría al no tener asociación previa.
- NFR-6: EL SISTEMA no requerirá configuración ni credenciales nuevas.

## Casos límite

- Cuenta sin categorías: lista vacía, sin error.
- Crear una categoría con un nombre existente en la misma cuenta cambiando solo
  mayúsculas o minúsculas: se reutiliza la existente, sin duplicado.
- Crear una categoría con el mismo nombre que otra cuenta: se crea para la cuenta
  actual, porque la unicidad es por cuenta.
- Renombrar una categoría conserva su identificador y actualiza el nombre en todas las
  lecturas que la exponen.
- Renombrar una categoría a un nombre ya existente en la misma cuenta: se rechaza el
  renombrado, se conserva el nombre actual y no se modifican los productos asociados.
- Nombre de categoría vacío, compuesto solo por espacios o con más de 30 caracteres al
  crear o renombrar: se rechaza la operación; los espacios exteriores se recortan.
- Eliminar una categoría con productos asociados: los productos quedan sin categoría
  y conservan el resto de sus datos.
- Eliminar una categoría sin productos asociados: se elimina sin error.
- Eliminar o renombrar una categoría inexistente o de otra cuenta: se trata como
  inexistente.
- Producto creado o actualizado con `categoryId` y `categoryName` a la vez: prevalece
  `categoryId` y se ignora `categoryName`.
- Producto actualizado sin `categoryId` ni `categoryName`: queda sin categoría.
- Producto con `categoryName` que ya existe en la cuenta: se reutiliza la categoría
  existente.
- Producto con `categoryName` que no existe: se crea la categoría y se asocia.
- `categoryName` vacío o compuesto solo por espacios al crear o actualizar un
  producto: equivale a ausencia de categoría.
- `categoryId` inexistente o de otra cuenta al crear o actualizar un producto: el
  producto se guarda sin categoría, sin informar del caso y con `category: null`.
- Producto sin `ownerAccountId` con `categoryId` o `categoryName`: se rechaza la
  operación sin persistir cambios.
- Producto sin categoría: las lecturas del panel y del catálogo público devuelven
  `category: null`.
- Producto publicado cuya categoría se elimina: sigue visible en el catálogo público
  con `category: null`.
- Producto publicado cuya categoría se renombra: sigue visible con el nuevo nombre de
  su categoría.
- Categoría creada por cuenta y reutilizada por un producto de otra cuenta: la
  categoría pertenece a la cuenta del producto, nunca se comparte entre cuentas.
- Productos existentes tras aplicar el cambio: quedan sin categoría sin perder sus
  datos ni su visibilidad.

## Fuera de alcance

- Las rutas del panel, el proxy autenticado y la validación de sesión
  (`fes-panel-api`, `account-api`).
- La interfaz de gestión de categorías y el selector de categoría en el formulario de
  producto (`fes-panel-web`).
- La agrupación de publicaciones, la pill visual de categoría y los filtros por
  categoría en el Storefront (`fes-client-web`).
- El filtrado de la lectura pública de publicaciones por categoría.
- La categoría en la reserva de stock o en los eventos de RabbitMQ.
- La jerarquía de categorías (subcategorías), el orden personalizado, las categorías
  por defecto, las categorías globales compartidas entre cuentas y las imágenes o
  descripciones de categoría.
- La fusión de categorías duplicadas o el traslado masivo de productos entre
  categorías.
- La lectura o escritura de tablas de `orders`, `payments` o `panel`.
- La purga física de productos o categorías.
- La autenticación, el login y la validación de sesión.
- La publicación de eventos de catálogo por RabbitMQ.
- El almacenamiento en caché, CDN o agregados de catálogo.
- La definición del esquema físico, las migraciones, las tablas, las clases, los
  paquetes y todo detalle técnico (pertenece al plan).

## Criterios de finalización

- Todos los RF con test automatizado en verde, incluidos el CRUD de categorías, la
  unicidad por cuenta ignorando mayúsculas, la reutilización al crear o asignar,
  la prioridad de `categoryId`, la creación inline por `categoryName`, la eliminación
  con productos que quedan sin categoría y la categoría en las tres lecturas.
- `./mvnw verify` en verde, incluido Checkstyle.
- Demo manual: crear, listar, renombrar y eliminar categorías de una cuenta;
  verificar que un nombre repetido ignorando mayúsculas reutiliza la categoría y que
  el mismo nombre en otra cuenta se crea aparte.
- Demo manual de productos: crear y editar productos con `categoryId`, con
  `categoryName` existente y nuevo, con ambos campos y sin ninguno; verificar la
  categoría en `GET /catalog/products`, `GET /catalog/publication` y `GET
  /catalog/publication/{id}`; verificar que un `categoryId` inexistente o ajeno deja
  el producto sin categoría, que un `categoryName` vacío equivale a sin categoría, que
  un producto sin dueño con categoría se rechaza y que renombrar a un nombre
  duplicado o usar un nombre de más de 30 caracteres se rechaza.
- Demo manual de eliminación: al eliminar una categoría, sus productos quedan con
  `category: null` y siguen accesibles y publicados igual que antes.
- La lectura pública, el resto del contrato del panel y los endpoints de Actuator
  responden igual que antes del cambio, salvo el nuevo campo `category`.

## Dudas abiertas

Ninguna.
