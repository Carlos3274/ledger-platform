# ADR-0005: Problem Details for all endpoints

- **Status:** Proposed
- **Date:** 2026-12-22

## Context

The API returns errors in more than one format today, depending on which
controller handled the request:

- `POST /transfers` returns RFC 9457 Problem Details
  (`application/problem+json`) through `TransferExceptionHandler`. That handler
  is scoped to `TransferController` only.
- `GET /accounts/{id}` returns `404` with an empty body when the account does
  not exist (`ResponseEntity.of(Optional.empty())`).
- Other errors on the account endpoints, such as a validation failure on
  `POST /accounts` or a malformed UUID in the path, fall through to Spring
  Boot's default error JSON (`timestamp`, `status`, `error`, `path`).

Spec 002 adds `GET /accounts/{id}/entries` with new 400 and 404 cases (bad
`limit`, bad `cursor`, unknown account). Without a decision, each new endpoint
would add to this mix. Clients would have to handle each format separately,
and an empty body gives them no reason for the error.

## Decision

**Every endpoint returns errors as RFC 9457 Problem Details**, with content
type `application/problem+json`. This covers 4xx and 5xx responses, including
errors raised by the framework (validation, type conversion of path and query
parameters, malformed JSON) as well as errors raised by our own code.

**`GET /accounts/{id}` 404 becomes a Problem Details 404.** The status code
does not change. Only the body and content type do.

**One application-wide exception handler** produces Problem Details for every
controller. It replaces the controller-scoped handler, so a new endpoint uses
the format without extra work. The `detail` field never exposes internal
information (stack traces, SQL, class names). Unexpected errors return a
generic 500 and are logged on the server.

## Alternatives considered

- **Keep per-controller formats:** no work now, but every client has to handle
  several shapes, and each new controller has to decide its format again.
  Rejected.
- **A custom error JSON (e.g. `{ "code": ..., "message": ... }`):** full
  control over the shape, but it is a format we would have to document and
  maintain ourselves. Spring already supports RFC 9457 through
  `ProblemDetail`, so a custom format would mean more code for a worse
  standard. Rejected.

## Consequences

- **Breaking change for `GET /accounts/{id}` 404:** a client that expected an
  empty body now receives a JSON body. The status code stays the same, so
  clients that only check the status are not affected.
- **Breaking change for account validation errors:** the Spring Boot default
  error JSON is replaced by Problem Details.
- Tests for error cases assert the status code, the
  `application/problem+json` content type and the `status` field of the body,
  for every endpoint.
- Moving error handling to a single application-wide handler must keep the
  existing transfer error responses unchanged. The spec 001 tests protect this.
- Later, an error can carry a stable `type` URI to identify the kind of error.
  This is not required now.
