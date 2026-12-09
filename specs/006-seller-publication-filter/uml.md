# UML 006 — catalog-api

## Secuencia principal

```mermaid
sequenceDiagram
  participant C as Visitante / Storefront
  participant CT as PublicationController
  participant S as PublicationService
  participant R as ProductRepository
  participant I as ProductImageRepository
  participant M as ProductResponseMapper

  C->>CT: GET /catalog/publication?sellerAccountId=<uuid>&name=<texto>&page=<n>&size=<n>
  CT->>S: list(name, page, size, sellerAccountId)
  S->>S: normaliza page/size/name y sellerAccountId

  alt sellerAccountId ausente o vacío
    S->>R: findPublished(...) o findPublishedByName(...)
  else sellerAccountId con formato inválido
    S-->>CT: PublicationPageResponse(items=[], totalItems=0, totalPages=0)
  else sellerAccountId UUID válido
    S->>R: findPublishedBySeller(...) o findPublishedBySellerAndName(...)
  end

  R-->>S: Page<Product> con totalElements y totalPages del filtro

  alt totalElements > 0 y page > totalPages
    S->>R: recarga la última página con la misma consulta
    R-->>S: Page<Product>
  end

  alt Page vacío
    S-->>CT: PublicationPageResponse(items=[], totalItems=0, totalPages=0)
  else Page con resultados
    S->>I: findByProductIdIn(productIds)
    I-->>S: List<ProductImage>
    S->>M: toPublicationPage(products, images, page, size, totalItems, totalPages)
    M-->>S: PublicationPageResponse
    S-->>CT: PublicationPageResponse
  end

  CT-->>C: 200 JSON { items, page, size, totalItems, totalPages }
```

Notas:

- Un UUID válido pero inexistente no se valida contra otra base: la consulta por
  `ownerAccountId` devuelve un `Page` vacío y los totales quedan en 0.
- Un `sellerAccountId` inválido retorna antes de tocar `ProductRepository` e
  `ProductImageRepository`.
- La respuesta y los ítems conservan la forma de `PublicationPageResponse` y
  `PublicationResponse`; no se agregan campos.

## Estructura

```mermaid
classDiagram
  class PublicationController {
    +list(name, page, size, sellerAccountId) PublicationPageResponse
  }

  class PublicationService {
    +list(name, rawPage, rawSize, rawSellerAccountId) PublicationPageResponse
    -findPage(name, sellerAccountId, page, size) Page~Product~
    -normalizeName(value) String
  }

  class ProductRepository {
    +findPublished(stage, minimumStock, pageable) Page~Product~
    +findPublishedByName(stage, minimumStock, name, pageable) Page~Product~
    +findPublishedBySeller(stage, minimumStock, sellerAccountId, pageable) Page~Product~
    +findPublishedBySellerAndName(stage, minimumStock, sellerAccountId, name, pageable) Page~Product~
  }

  class ProductImageRepository {
    +findByProductIdIn(productIds) List~ProductImage~
  }

  class ProductResponseMapper {
    +toPublicationPage(products, imagesByProductId, page, size, totalItems, totalPages) PublicationPageResponse
  }

  class PublicationPageResponse {
    +List~PublicationResponse~ items
    +int page
    +int size
    +long totalItems
    +int totalPages
  }

  class PublicationResponse {
    +UUID id
    +String name
    +BigDecimal price
    +Currency currency
    +Integer stock
    +List~ProductImageResponse~ images
  }

  class Product {
    +UUID id
    +UUID ownerAccountId
    +String name
    +Integer stock
    +ProductStage stage
    +Instant deletedAt
    +Instant createdAt
  }

  PublicationController --> PublicationService
  PublicationService --> ProductRepository
  PublicationService --> ProductImageRepository
  PublicationService --> ProductResponseMapper
  ProductRepository --> Product : filtra por ownerAccountId
  ProductResponseMapper ..> PublicationPageResponse
  PublicationPageResponse --> PublicationResponse
```

- `PublicationController` no accede a repositorios: solo reenvía al servicio
  (Layered, `/spring-boot-layered-template`).
- Las dos consultas nuevas viven en `ProductRepository` y replican la visibilidad de
  `findPublished`/`findPublishedByName`, sumando `ownerAccountId = :sellerAccountId`.
- `PublicationPageResponse` y `PublicationResponse` no cambian; el mapper mantiene sus
  firmas.
