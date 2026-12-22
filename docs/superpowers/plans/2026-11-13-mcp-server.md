# SaaSForge MCP Server Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans to implement this plan inline.

**Goal:** Authenticated internal clients can discover and call an explicitly registered read-only example.

**Architecture:** A Spring MVC controller enters the existing authentication chain, then passes a bounded JSON-RPC request and explicit security context to the Java SDK stateless server. An immutable registry filters and authorizes tools through IAM.

**Tech Stack:** Java 21, Spring Boot MVC, Jackson 3, MCP Java SDK, Flyway, PostgreSQL.

**Spec:** [SaaSForge 入站 MCP Server](../specs/2026-11-13-mcp-server-design.md)

## Global Constraints

Use `/api/v1/mcp`, accept 2025-06-18, require SYS_USER, and respect each tool's authentication methods and permission. No request identity override, sessions, table changes or business data. Add one permission catalog row with a SYSTEM execution reference.

## Review Focus

- A direct call to an unlisted tool must fail even when its arguments are malformed.
- A Key belonging to an admin without the explicit Key grant must fail.
- A caller-supplied Origin, invalid version or oversized payload cannot reach a handler.
- Large numeric RPC IDs keep their original JSON type and value.
- The second App or tenant never inherits the first caller's permission or context.

## Tasks

- [x] Add MVC tests for the absent endpoint, then implement the controller, protocol adapter, IAM tool registry and example. Verify with `McpServerWebMvcTest`.
- [x] Add the permission via a new Flyway migration and update complete chain assertions. Exercise full application startup and real HTTP plus IAM with `McpServerHttpLiveTest`.
- [x] Document curl and the extension contract, inspect the patch, run affected authentication, Agent MCP and migration checks, and record the results.

## Verification

- Real HTTP on the full application with isolated PostgreSQL 16: Bearer and API Key, official MCP Java client, current IAM grants and revocation, App and tenant isolation. The example returned 42 and did not access business data.
- MVC protocol, authentication interceptor, outbound MCP, permission audit, PostgreSQL 16/18 initialization, current schema, permission catalog and zero-FK regression classes passed. Verification used focused runs; the full Maven suite was not run.
- Console lint, type check, build, and design gate passed. The first full frontend run had three timeouts and one signing identity assertion failure. After bounding Vitest concurrency and stabilizing the affected tests, the default frontend suite passed all 4,237 tests across 485 files.
