// @ts-check
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

// ```mermaid blocks become <pre class="mermaid">, rendered in the browser by mermaid (see head).
function rehypePreMermaid() {
	return (tree) => {
		function visit(node) {
			if (!node.children) return;
			for (let i = 0; i < node.children.length; i++) {
				const child = node.children[i];
				if (
					child.tagName === 'pre' &&
					child.children?.[0]?.tagName === 'code' &&
					child.children[0].properties?.className?.includes('language-mermaid')
				) {
					const code = child.children[0].children[0]?.value || '';
					node.children[i] = {
						type: 'element',
						tagName: 'pre',
						properties: { className: ['mermaid'] },
						children: [{ type: 'text', value: code }],
					};
				} else {
					visit(child);
				}
			}
		}
		visit(tree);
	};
}

export default defineConfig({
	site: 'https://baton.mateu.io',
	markdown: {
		rehypePlugins: [rehypePreMermaid],
	},
	integrations: [
		starlight({
			title: 'Baton',
			description: 'Open-source platform to govern and run AI agents: catalogues, agent runtime, APIs as MCP, workflows and flows.',
			favicon: '/favicon.svg',
			head: [
				{
					tag: 'script',
					attrs: { type: 'module' },
					content: `import mermaid from 'https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.esm.min.mjs'; mermaid.initialize({ startOnLoad: true, theme: 'dark' });`,
				},
			],
			social: [
				{ icon: 'github', label: 'GitHub', href: 'https://github.com/miguelperezcolom/ai-baton' },
			],
			editLink: {
				baseUrl: 'https://github.com/miguelperezcolom/ai-baton/edit/main/doc/',
			},
			sidebar: [
				{
					label: 'Getting started',
					items: [
						{ label: 'Introduction', slug: 'guides/introduction' },
						{ label: 'Baton compared', slug: 'guides/comparison' },
						{ label: 'Quickstart', slug: 'guides/quickstart' },
						{ label: 'Deploy on Kubernetes', slug: 'guides/deploy-kubernetes' },
						{ label: 'Deploy on one server', slug: 'guides/deploy-vm' },
						{ label: 'Architecture', slug: 'guides/architecture' },
						{ label: 'The console', slug: 'guides/console' },
					],
				},
				{
					label: 'Tutorials',
					items: [
						{ label: 'Your first agent', slug: 'tutorials/first-agent' },
						{ label: 'Expose a REST API as tools', slug: 'tutorials/rest-api-as-tools' },
						{ label: 'Expose a SOAP service as tools', slug: 'tutorials/soap-service-as-tools' },
						{ label: 'Build a knowledge base', slug: 'tutorials/knowledge-base' },
						{ label: 'Your Claude Code, remotely', slug: 'tutorials/remote-claude-code' },
						{ label: 'A booking assistant with state', slug: 'tutorials/booking-assistant' },
					],
				},
				{
					label: 'Catalogues',
					items: [
						{ label: 'Overview', slug: 'catalogues' },
						{ label: 'Models', slug: 'catalogues/models' },
						{ label: 'MCP servers', slug: 'catalogues/mcp-servers' },
						{ label: 'APIs as MCP', slug: 'catalogues/apis-as-mcp' },
						{ label: 'RAG sources', slug: 'catalogues/rag-sources' },
						{ label: 'Agents', slug: 'catalogues/agents' },
						{ label: 'Claude Code accounts', slug: 'catalogues/claude-code-accounts' },
						{ label: 'Routes and budgets', slug: 'catalogues/routes-and-budgets' },
					],
				},
				{
					label: 'Guides',
					items: [
						{ label: 'Conversations and state', slug: 'guides/conversations-and-state' },
						{ label: 'Agent activity', slug: 'guides/agent-activity' },
						{ label: 'GitHub autopilot', slug: 'guides/github-autopilot' },
						{ label: 'Routes, guardrails and budgets', slug: 'guides/routing-guardrails-budgets' },
						{ label: 'GitOps', slug: 'guides/gitops' },
						{ label: 'Security', slug: 'guides/security' },
						{ label: 'EventConductor', slug: 'guides/eventconductor' },
						{ label: 'Flows', slug: 'guides/flows' },
					],
				},
				{
					label: 'Reference',
					items: [
						{ label: 'Configuration', slug: 'reference/configuration' },
						{ label: 'HTTP endpoints', slug: 'reference/http-api' },
						{ label: 'Troubleshooting', slug: 'reference/troubleshooting' },
					],
				},
			],
		}),
	],
});
