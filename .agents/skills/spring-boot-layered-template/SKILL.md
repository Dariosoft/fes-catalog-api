---
name: spring-boot-layered-template
description: Use when adding, moving, or reviewing Java classes in layered Spring Boot projects when the basic controller, service, repository, model, dto, config, and exception folders are not enough to place a responsibility clearly.
---

# Spring Boot Layered Template

This skill complements `spring-boot-project-creator` in its Layered option.

The base skill defines the minimum structure for a layered Spring Boot project. This skill adds criteria for deciding where to place classes that appear during implementation and do not fit cleanly into the most basic folders.

# Core Idea

Not every class that uses Spring belongs in `config`.
Not every class used by a service belongs in `service`.
Not every static class belongs in `util`.
Not every class that participates in a business flow contains business logic.

The folder should express the class's main responsibility.

# Base Layered Structure

Use the basic folders for obvious cases:

- `controller/`: HTTP endpoints, request-to-use-case conversion, response building.
- Every `@RestController` declares its own `rootPath` with a class-level `@RequestMapping` (for example `/products`, `/publication`, `/shop`); method mappings stay relative to it.
- `service/`: use cases, business orchestration, coordination between repositories, models, validations, and external clients.
- `repository/`: persistence access.
- `model/`: persistence entities (the database models) and nothing else. See the Model Folder Rule below.
- `model/dto/`: transport objects that enter or leave through APIs, events, or external contracts.
- For multi-field use-case inputs, pass a single command or value record (for example `ShopDetails`, `ProductDetails`) instead of positional parameters; adding a field then changes the record and its mapping, not every call site.
- Inside `model/dto/`, organize DTOs into `request/` for HTTP request bodies, `in/` for inbound commands or external input records (for example `ShopDetails`, `ProductDetails`, `GoogleProfile`), and `out/` for public response contracts (for example `ShopResponse`, `ErrorResponse`).
- Name DTOs by direction: every class in `model/dto/in` ends with `Details`, every class in `model/dto/out` ends with `Response`, and every class in `model/dto/request` ends with `Request` (replace `Form` with `Request`).
- Give every `*Details` and `*Response` DTO a static factory that maps from its source (prefer `from(...)`; semantic factories such as `anonymous`/`authenticated` or `opened`/`failed` are acceptable when there is no single source), and use it at construction sites instead of the canonical constructor; request DTOs are populated by the HTTP binding.
- `model/enums/`: enums used by models and DTOs.
- `model/converters/`: converters (for example, JPA `AttributeConverter`) that map a model value to/from its stored representation.
- `config/`: properties, beans, framework configuration, CORS, security, serializers, clients configured as infrastructure.
- `exception/`: custom exceptions and error types.

# Model Folder Rule

Every directory named `model/` — at the package root or nested (for example `messaging/rabbit/model/`, `messaging/kafka/model/`, or `messaging/outbox/model/`) — keeps only JPA persistence entities directly in its root (`@Entity`, `@Embeddable`, `@MappedSuperclass`).

Any class that is not a Postgres entity must not live directly under `model/`. Put DTOs, request/response records, broker payloads, envelopes, message items, and query projections in a `dto/` subfolder (for example `model/dto/` or `messaging/rabbit/model/dto/`). Keep enums in `model/enums/` and converters in `model/converters/`.

# Entity and Contract Cohesion

Do not add columns to an existing entity/table for a distinct subdomain or a group of fields with its own lifecycle (theme, settings, profile). Model it as a related entity/table with a clear 1:1 or 1:N relationship, cascade/orphan removal where the parent owns it, and expose it through a dedicated nested DTO. Never flatten related-entity fields into the parent's response DTO.

# Dependency Direction

`controller/` never accesses `repository/`, JPA, or storage/API clients directly: it calls `service/` and builds the HTTP response. Persistence and external access live in `service/` (through `repository/` and `client/`). Repositories and clients are never injected into controllers.

# Boilerplate: Lombok

Use Lombok annotations instead of hand-written accessors: `@Getter` on classes that need read access (models), and `@Setter` only when a mutable setter is truly needed. Do not write manual `getX`/`setX` methods.

# Allowed Extensions

When the base structure falls short, infrastructure or protocol folders can be added, as long as they have a concrete and stable name.

Avoid generic dumping grounds such as `helper/`, `helpers/`, `common/`, `shared/`; use them only when there is no more precise responsibility.

`util/` (or `utils/`) is allowed for small, stateless, cross-cutting behaviors reused across the codebase — for example `util/UrlUtils` to join URLs. Give the class a specific name that expresses the behavior; never create a single `Utils` or `Constants` catch-all.

# `client/`

Use `client/` for code that belongs to the integration boundary with external systems, external APIs, internal APIs from other services, SDKs, or external protocols.

`client` does not only mean "the class that performs HTTP". It can include mechanisms required to communicate correctly with that API or protocol.

Examples:

- `client/oauth/GoogleOAuthClient`
- `client/oauth/OAuthStateCodec`
- `client/payment/PaymentGatewayClient`
- `client/email/EmailProviderClient`
- `client/catalog/CatalogApiClient`

Use subfolders by provider, protocol, or bounded integration:

- `client/oauth/`
- `client/google/`
- `client/stripe/`
- `client/email/`
- `client/catalog/`

Do not put in `client/`:

- creation or update logic for owned entities
- access to owned repositories
- domain business rules
- HTTP response building for your controllers

# `http/`

Use `http/` for reusable HTTP transport pieces that are not controllers.

Examples:

- `http/cookie/SessionCookieWriter`
- `http/header/CorrelationIdHeader`
- `http/filter/RequestLoggingFilter`
- `http/problem/ProblemDetailsFactory`

Use subfolders by artifact or mechanism:

- `http/cookie/`
- `http/header/`
- `http/filter/`
- `http/problem/`

Do not put in `http/`:

- use cases
- business logic
- database access
- domain DTOs that do not depend on HTTP

# `auth/` or `security/`

Use `auth/` or `security/` when the class represents cross-cutting authentication, authorization, token, claim, password, or security policy mechanisms.

Examples:

- `auth/jwt/JwtTokenFactory`
- `auth/password/PasswordPolicy`
- `auth/session/SessionPrincipal`
- `security/role/RoleEvaluator`

Prefer `auth/` when the concept is more closely tied to identity, login, sessions, or tokens.
Prefer `security/` when the concept is more closely tied to authorization, filters, access rules, or Spring Security integration.

# `messaging/` or `event/`

Use `messaging/` for broker infrastructure, publishers, consumers, serializers, or messaging adapters.

Use `event/` for domain/application events when they are concepts owned by the system and not broker details.

Examples:

- `messaging/rabbit/AccountEventPublisher`
- `messaging/rabbit/AccountCreatedMessage`
- `event/AccountCreatedEvent`

Do not mix broker payloads with domain events if they have different responsibilities.

## `messaging/rabbit/` subfolders

When `messaging/rabbit/` grows beyond a single adapter, split it by responsibility:

- `model/`: persistence entities only, following the Model Folder Rule. Broker payloads are not entities.
- `model/dto/`: broker payload records, including nested message items.
- `listener/`: `@RabbitListener` consumers.
- `reader/`: tolerant readers or parsers for broker payloads.
- `codec/`: encoders or decoders for a specific broker payload when serialization is a separate responsibility.
- `publisher/`: publishers and dead-letter publishers.
- Keep shared, cross-cutting retry helpers (for example `RetryAttempts`) at the
  `messaging/rabbit/` root.
- Mirror the same subfolders in tests.

Do not leave payloads, listeners, readers and publishers flat in `messaging/rabbit/`
when the package contains more than one adapter responsibility.

# `mapper/`

Use `mapper/` when there are repeated conversions between models, DTOs, entities, or external payloads.

Examples:

- `mapper/AccountResponseMapper`
- `mapper/GoogleProfileMapper`

Do not create `mapper/` for a trivial conversion used only once. In that case, keeping the code close to its usage is usually simpler.

# `validation/`

Use `validation/` for reusable validators that are not a complete use case.

Examples:

- `validation/ReturnUrlValidator`
- `validation/PasswordStrengthValidator`

If the validation is a central part of a use case and is not reused, it can stay in `service/`.

# Distinguishing Similar Responsibilities

A class that reads properties does not necessarily belong in `config`.

Example: a cookie writer can depend on properties, but its responsibility is to build cookies. It can go in `http/cookie/`.

A class used by a service does not necessarily belong in `service`.

Example: an OAuth client can be used by a login service, but its responsibility is external integration. It can go in `client/oauth/`.

A static class does not necessarily belong in `util`.

Example: an OAuth `state` codec can have static methods, but its responsibility is encoding a specific protocol payload. It can go in `client/oauth/`.

# Recommended Names

Use names that express role and responsibility:

- `Client`: integration with an API, SDK, external service, or external protocol.
- `Codec`: encodes and decodes a specific payload.
- `Writer`: serializes information into an external or transport artifact.
- `Reader`: extracts information from an external or transport artifact.
- `Factory`: builds objects when construction has rules or variants.
- `Mapper`: converts between two representations.
- `Validator`: validates a reusable rule.
- `Publisher`: publishes messages or events.
- `Consumer` or `Listener`: consumes messages or events.

Avoid ambiguous names:

- `Helper`
- `Manager`
- `Processor`
- `Handler` when there is no clear framework or pattern behind it
- `Utils` when it is a catch-all; prefer a specific `*Utils` name (for example `UrlUtils`).

# Class Boundaries

Do not hide meaningful responsibilities as inner classes inside a larger class.

Use a separate top-level class when the collaborator:

- has its own concrete responsibility
- performs external I/O or protocol-specific work
- is worth naming in tests or documentation
- can be replaced with a fake, stub, or alternate implementation
- makes the parent class know too much about low-level details

Example: keep `GoogleOAuthClient`, `TokenExchange`, and `HttpTokenExchange` as separate files instead of nesting the HTTP token exchange implementation inside the client facade.

Inner classes are acceptable only for tiny private implementation details that have no independent responsibility and are not useful to test, name, or document separately.

# Constants

Use constants for stable contract values that are meaningful across a feature or protocol.

Good candidates:

- query parameter names
- cookie names and cookie attributes
- external provider claim names
- fixed fallback URLs or error markers
- protocol values reused across classes or tests

Prefer a `constants/` package with small categorized files such as `OAuthParameters`, `GoogleClaims`, `SessionCookies`, or `LoginRedirects`.

Do not create a single global `Constants` class. It becomes a dumping ground and hides ownership.

Do not extract strings just because they exist. Keep literals inline when they are clearer next to their framework annotation or local rule.

In particular, keep HTTP routes inline in Spring annotations unless the same path must be assembled outside annotations and there is real risk of divergence. For example, `@RequestMapping("/accounts")` and `@GetMapping("/session")` are usually clearer than route constants.

Do not move JPA table/column names, `requireNonNull` parameter names, or one-off validation messages into constants unless they are reused outside their declaring class.

# Decision Checklist

Before creating or moving a class, answer:

- Does it expose an HTTP endpoint? `controller/`.
- Does it coordinate a use case or business rules? `service/`.
- Does it access persistence? `repository/`.
- Does it configure Spring, beans, properties, or framework behavior? `config/`.
- Does it talk to an API, SDK, provider, or external protocol? `client/<provider-or-protocol>/`.
- Does it build or parse HTTP artifacts such as cookies, headers, filters, or problem details? `http/<artifact>/`.
- Does it represent authentication, authorization, tokens, password, or a principal? `auth/` or `security/`.
- Does it publish or consume messages/events from a broker? `messaging/` (follow the `messaging/rabbit/` subfolder rules above).
- Is it a broker payload? `messaging/rabbit/model/dto/` (never directly in `model/`).
- Does it consume a queue? `messaging/rabbit/listener/`.
- Does it parse a broker payload? `messaging/rabbit/reader/`.
- Does it encode or decode a broker payload? `messaging/rabbit/codec/`.
- Does it publish to an exchange or queue? `messaging/rabbit/publisher/`.
- Is it a shared retry helper used by broker adapters? `messaging/rabbit/` root.
- Does it represent an application-owned event? `event/`.
- Does it repeatedly convert between representations? `mapper/`.
- Does it validate a reusable rule? `validation/`.
- Is it an input/output DTO? `model/dto/`.
- Does an endpoint take several input parameters, whatever the HTTP method? Bind them to one validated request object (`@Valid`, plus `@ModelAttribute` for query params) instead of stacking `@RequestParam`s or widening the handler signature; GET still carries filters as query params, and only when the filter set outgrows the URL switch to a POST search endpoint with a body.
- Is it an enum? `model/enums/`.
- Does it convert a model value to or from its stored form? `model/converters/`.
- Is it a domain/application concept? `model/` (persistence entity).

# Minimum Change Rule

Do not add a new folder for a single class if the benefit is not clear.

Add a new folder when:

- it avoids polluting `service/`, `config/`, or `controller/`
- it expresses a stable responsibility
- it will likely group more classes of the same kind in the future
- it reduces ambiguity for future changes
