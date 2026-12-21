# Bundled third-party files in this directory

- `base.css` — original for Eta project space (no upstream code).
- `md.js` — concatenates:
  - marked v12.0.2 — MIT License — https://github.com/markedjs/marked
  - DOMPurify 3.2.6 — Apache License 2.0 / Mozilla Public License 2.0 — https://github.com/cure53/DOMPurify
  - wrapper exposing `EtaSpaceMarkdown.render(markdown)` / `renderInline(text)` (original for Eta).

Downloaded from the npm registry packages `marked@12.0.2` and `dompurify@3.2.6`; license headers are kept at the top of each bundled segment.
