# Baton documentation site

Astro + Starlight, published at https://baton.mateu.io by `.github/workflows/docs.yml`.

The pages are `../docs/*.md`, copied in by `scripts/sync-docs.mjs` on every `dev` and `build` (the
control plane bundles the same files for its assistant, so they stay the one source). Only the
landing page, `src/content/docs/index.mdx`, lives here. Edit the docs in `../docs`.

```bash
npm ci
npm run dev      # http://localhost:4321
npm run build    # → dist/
```
