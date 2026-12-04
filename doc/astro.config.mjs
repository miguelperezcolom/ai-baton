// @ts-check
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

// The pages come from ../docs (see scripts/sync-docs.mjs); only the landing page lives here.
export default defineConfig({
	site: 'https://baton.mateu.io',
	integrations: [
		starlight({
			title: 'Baton',
			description: 'Open-source platform to govern and run AI agents: catalogues, agent runtime, APIs as MCP, workflows and flows.',
			favicon: '/favicon.svg',
			social: [
				{ icon: 'github', label: 'GitHub', href: 'https://github.com/miguelperezcolom/ai-baton' },
			],
			sidebar: [
				{
					label: 'Start here',
					items: [
						{ label: 'Overview', slug: 'overview' },
						{ label: 'Quickstart', slug: 'quickstart' },
					],
				},
				{
					label: 'Using Baton',
					items: [
						{ label: 'Catalogues', slug: 'catalogues' },
						{ label: 'Routes, guardrails, budgets, A2A', slug: 'routing-guardrails-budgets' },
						{ label: 'GitOps', slug: 'gitops' },
						{ label: 'Agents in EventConductor workflows', slug: 'eventconductor' },
						{ label: 'Flows', slug: 'flows' },
					],
				},
				{
					label: 'Operating Baton',
					items: [
						{ label: 'Security', slug: 'security' },
						{ label: 'Configuration reference', slug: 'configuration' },
					],
				},
			],
		}),
	],
});
