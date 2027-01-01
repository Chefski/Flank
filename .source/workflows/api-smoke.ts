import { defineWorkflow, manual, schedule } from '@tanstack-source/ci'

export default defineWorkflow('api-smoke', {
  on: [schedule('0 6 * * 1'), manual()],
  cancelOlderRuns: false,
})
  .job('upstream', {
    image: 'ghcr.io/astral-sh/uv:0.11.7-python3.13-trixie',
    egress: ['www.vlr.gg', 'vlr.gg', 'pypi.org', 'files.pythonhosted.org'],
    timeoutMinutes: 10,
    steps: [
      {
        name: 'Check vlr.gg homepage',
        run: `status=$(curl -s -o /dev/null -w "%{http_code}" --max-time 15 "https://www.vlr.gg")
echo "vlr.gg returned $status"
[ "$status" -eq 200 ] || exit 1
`,
      },
      {
        name: 'Check vlr.gg events page',
        run: `status=$(curl -s -o /dev/null -w "%{http_code}" --max-time 15 "https://www.vlr.gg/events")
echo "vlr.gg/events returned $status"
[ "$status" -eq 200 ] || exit 1
`,
      },
      {
        name: 'Check vlr.gg rankings page',
        run: `status=$(curl -s -o /dev/null -w "%{http_code}" --max-time 15 "https://www.vlr.gg/rankings")
echo "vlr.gg/rankings returned $status"
[ "$status" -eq 200 ] || exit 1
`,
      },
    ],
  })
  .job('api-smoke', {
    image: 'ghcr.io/astral-sh/uv:0.11.7-python3.13-trixie',
    egress: ['www.vlr.gg', 'vlr.gg', 'pypi.org', 'files.pythonhosted.org'],
    timeoutMinutes: 10,
    defaults: { workingDirectory: 'api' },
    env: { UV_PYTHON: '3.13' },
    steps: [
      { name: 'Install locked dependencies', run: 'uv sync --locked' },
      { name: 'Start API and probe endpoints', run: 'bash ../.source/scripts/smoke.sh' },
    ],
  })
