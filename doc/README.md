# Baton documentation site

Astro + Starlight, published at https://baton.mateu.io by Netlify, which builds it from this
repository as the root `netlify.toml` says (a deploy preview for every pull request).
`.github/workflows/docs.yml` builds it on pull requests too.

The pages are `src/content/docs/**/*.md`, the one source of the documentation: the control plane
bundles the same files for its assistant (the `baton-docs` RAG seed).

```bash
npm ci
npm run dev      # http://localhost:4321
npm run build    # → dist/
```
