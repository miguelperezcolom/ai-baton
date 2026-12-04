// Copies ../docs/*.md (the one source of the documentation: the control plane bundles the same
// files for its assistant) into Starlight's content folder: the first "# Title" becomes the
// page's frontmatter, and links between the files (foo.md, foo.md#bar) become site links.
import { readFileSync, writeFileSync, readdirSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const source = join(here, '..', '..', 'docs');
const target = join(here, '..', 'src', 'content', 'docs');
mkdirSync(target, { recursive: true });

for (const file of readdirSync(source).filter((f) => f.endsWith('.md'))) {
	const text = readFileSync(join(source, file), 'utf8');
	const heading = text.match(/^# (.+)$/m);
	const title = heading ? heading[1].trim() : file.replace(/\.md$/, '');
	const body = (heading ? text.replace(heading[0], '') : text)
		.replace(/\]\((?!https?:)([\w-]+)\.md(#[\w-]*)?\)/g, (_, page, anchor) => `](/${page}/${anchor ?? ''})`)
		.replace(/^\s+/, '');
	const front = `---\ntitle: ${JSON.stringify(title)}\neditUrl: https://github.com/miguelperezcolom/ai-baton/edit/main/docs/${file}\n---\n\n`;
	writeFileSync(join(target, file), front + body);
	console.log(`docs/${file} → ${title}`);
}
