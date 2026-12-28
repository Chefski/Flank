import { defineWorkflow, manual, pullRequest, push } from '@tanstack-source/ci'

export default defineWorkflow('push-ci', {
  on: [
    manual(),
    push({ branches: ['dev', 'main'], paths: ['push/**', '.source/workflows/push-ci.ts'] }),
    pullRequest({ branches: ['dev', 'main'], paths: ['push/**', '.source/workflows/push-ci.ts'] }),
  ],
  cancelOlderRuns: false,
  defaults: { workingDirectory: 'push' },
})
  .job('test', {
    timeoutMinutes: 10,
    image: "node:24-bookworm",
    env: { WRANGLER_SEND_METRICS: "false" },
    egress: ['registry.npmjs.org'],
    steps: [
      { name: 'Install', run: 'npm ci' },
      { name: 'Run tests', run: 'npm test' },
      { name: 'Check that it bundles', run: 'npx wrangler deploy --dry-run' },
    ],
  })
