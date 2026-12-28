import { defineWorkflow, manual, pullRequest, push } from '@tanstack-source/ci'

const filters = { branches: ['dev', 'main'], paths: ['api/**', '.source/workflows/api-ci.ts'] }

export default defineWorkflow('api-ci', {
  on: [push(filters), pullRequest(filters), manual()],
  cancelOlderRuns: false,
}).job('test', {
  timeoutMinutes: 15,
  matrix: { python: ['3.11', '3.12', '3.13', '3.14', '3.15'] },
  image: 'ghcr.io/astral-sh/uv:0.14.0-python3.13-trixie',
  egress: ['pypi.org', 'files.pythonhosted.org', 'github.com', 'release-assets.githubusercontent.com', 'releases.astral.sh'],
  // GitHub runs the live selector suite on every API PR and release. Source's
  // outbound proxy loops on /stats, so keep those requests on the GitHub runner.
  steps: [
    {
      name: 'Install locked dependencies, lint, audit and test',
      do: (ctx) => ctx.sh`set -e
        cd api
        export UV_PYTHON=${ctx.matrix.python}
        uv sync --locked
        uv run --locked ruff check
        uv run --locked pip-audit
        uv run --locked pytest -q --ignore=tests/test_vlr_selectors.py --cov --cov-report=term-missing --cov-fail-under=50`,
    },
  ],
})
