# PDF Native Layout Implementation Plan

> **For agentic workers:** Use Superpowers test-driven development and verify each task against the requested acceptance cases.

**Goal** Add per-page native PDF text blocks and coordinates to SaaSForge and apply the existing v2 layout rules.

**Architecture** The PDF module extracts native text in the displayed CropBox coordinate system. File parsing exposes the opt-in `document.pdf-layout-extract@1` EXTRACT processor, resolves the original PDF from trusted prepared-page provenance, and saves restricted layout evidence. PAGE-granularity strategy extraction can run the existing OCR-backed processor only for pages with proven missing native content.

**Tech stack** Java 21, PDFBox 3, existing file-parsing Profiles, evidence, and strategy runtime.

**Spec** The chat-approved SaaSForge-only scope on 2026-11-09.

## Constraints and review focus

- Preserve existing text, OCR, and Flow contracts. Bind per-page geometry to the actual PDF and prepared page. Keep evidence separate from OCR.
- Validate rotation, nonzero CropBox, multiple columns, image-only pages, and corrupted provenance.
- Confirm exact field evidence and fallback scope with generated PDFs. Keep hard failures outside the fallback classification.

## Tasks

- [x] Add PDF-module fixture tests, observe failure, and implement `PdfBoxPageLayout.extract(PDDocument, int)`.
- [x] Add processor and assembly tests, observe failure, register the EXTRACT processor, reuse layout rules, and save restricted evidence.
- [x] Publish Profiles and run generated mixed PDFs with PAGE fallback. Verify candidate content, persisted source evidence, and calls confined to scanning pages.
- [x] Document the opt-in configuration and run focused verification and independent review.

## Verification

The Java 21 reactor run selected 152 tests across PDF, file parsing and the application. All passed without skips. The application run published a fixed PAGE route with a native layout strategy and an OCR fallback, verified three ordered page artifacts, and observed one controlled OCR call on the scan. The evidence read used the existing request and target Handler authorization.
