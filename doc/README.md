# Baton documentation site

Astro + Starlight, published at https://baton.mateu.io by Netlify, which builds it from this
repository as the root `netlify.toml` says (a deploy preview for every pull request).
`.github/workflows/docs.yml` builds it on pull requests too.

The pages are `../docs/*.md`, copied in by `scripts/sync-docs.mjs` on every `dev` and `build` (the
control plane bundles the same files for its assistant, so they stay the one source). Only the
landing page, `src/content/docs/index.mdx`, lives here. Edit the docs in `../docs`.

```bash
npm ci
npm run dev      # http://localhost:4321
npm run build    # → dist/
```
