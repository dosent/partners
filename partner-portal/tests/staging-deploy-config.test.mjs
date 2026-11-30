import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawn, spawnSync } from 'node:child_process';
import { once } from 'node:events';
import test from 'node:test';
import { parseEnv } from 'node:util';
import { parse } from 'yaml';

const compose = parse(readFileSync(new URL('../compose.yaml', import.meta.url), 'utf8'));
const stagingDefaults = () => parseEnv(readFileSync(new URL('../.env.staging.example', import.meta.url), 'utf8'));

// Resolve the ${NAME:-default} expressions used in port/auth configuration.
function resolve(value, env = {}) {
  return value.replace(/\$\{(\w+):-([^}]*)\}/g, (_, name, fallback) => env[name] || fallback);
}

function bindings(service, env = {}) {
  return (service.ports ?? []).map((port) => {
    const parts = resolve(port, env).split(':');
    return parts.length === 3
      ? { host: parts[0], published: parts[1], target: parts[2] }
      : { host: '0.0.0.0', published: parts[0], target: parts[1] };
  });
}

test('frontend_is_the_only_public_service', () => {
  const publicServices = Object.entries(compose.services)
    .filter(([, service]) => bindings(service).some(({ host }) => host !== '127.0.0.1'))
    .map(([name]) => name);
  assert.deepEqual(publicServices, ['frontend']);
  assert.deepEqual(bindings(compose.services.frontend, {
    PORTAL_BIND_ADDRESS: '192.0.2.10', PORTAL_PORT: '18088',
  }), [{ host: '192.0.2.10', published: '18088', target: '80' }]);
  for (const name of ['backend', 'postgres', 'clamav']) {
    assert.deepEqual(bindings(compose.services[name]), [], `${name} must remain internal`);
  }
});

test('mcp_and_minio_bind_to_loopback', () => {
  assert.deepEqual(bindings(compose.services.mcp), [
    { host: '127.0.0.1', published: '8081', target: '8081' },
  ]);
  assert.deepEqual(bindings(compose.services['object-storage']), [
    { host: '127.0.0.1', published: '9000', target: '9000' },
    { host: '127.0.0.1', published: '9001', target: '9001' },
  ]);
  assert.deepEqual(bindings(compose.services.frontend, stagingDefaults()), [
    { host: '0.0.0.0', published: '8088', target: '80' },
  ]);
});

test('stateful_volumes_are_named_and_stable', () => {
  assert.deepEqual(Object.keys(compose.volumes).sort(), ['object-storage-data', 'postgres-data']);
  assert.deepEqual(compose.services.postgres.volumes, ['postgres-data:/var/lib/postgresql/data']);
  assert.deepEqual(compose.services['object-storage'].volumes, ['object-storage-data:/data']);
  for (const volume of Object.values(compose.volumes)) {
    assert.equal(volume?.name, undefined, 'volume names must use the fixed deployment project');
    assert.equal(volume?.driver_opts, undefined, 'data volumes must not depend on a release host path');
  }
});

test('auth_providers_are_disabled_by_staging_defaults', () => {
  const env = stagingDefaults();
  for (const name of ['LDAP_ENABLED', 'YANDEX_ID_ENABLED']) {
    assert.equal(env[name], 'false');
    assert.equal(resolve(compose.services.backend.environment[name], env), 'false');
    assert.equal(resolve(compose.services.backend.environment[name]), 'false');
  }
  assert.equal(env.YANDEX_CLIENT_ID, '');
  assert.equal(env.YANDEX_CLIENT_SECRET, '');
  assert.equal(env.SESSION_COOKIE_SECURE, 'false');
});

const workflowPath = new URL('../../.github/workflows/deploy-staging.yml', import.meta.url);
function workflow() {
  assert.ok(existsSync(workflowPath), 'staging deployment workflow must exist');
  return parse(readFileSync(workflowPath, 'utf8'));
}
function step(id) {
  const result = Object.values(workflow().jobs).flatMap((job) => job.steps).find((entry) => entry.id === id);
  assert.ok(result?.run, `workflow must provide executable ${id} step`);
  return result;
}
function shell(script, cwd, env = {}) {
  return spawnSync('bash', ['-euo', 'pipefail', '-c', script], {
    cwd, encoding: 'utf8', env: { ...process.env, ...env },
  });
}
function git(cwd, ...args) {
  const result = spawnSync('git', args, { cwd, encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
  return result.stdout.trim();
}
function repository(t) {
  const root = mkdtempSync(join(tmpdir(), 'staging-workflow-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  git(root, 'init', '--initial-branch=master');
  git(root, 'config', 'user.email', 'fixture@example.invalid');
  git(root, 'config', 'user.name', 'Workflow fixture');
  const files = {
    'outside.txt': 'not portal',
    'partner-portal/compose.yaml': 'services: {}',
    'partner-portal/deploy/staging/deploy.sh': '#!/bin/bash\nexit 0\n',
    'partner-portal/src/app.js': 'portal',
    'partner-portal/.env.example': 'SAFE=example',
    'partner-portal/.env.staging.example': 'SAFE=example',
    'partner-portal/.env': 'PRIVATE=fixture',
    'partner-portal/backend/.env.secret': 'PRIVATE=fixture',
    'partner-portal/node_modules/package/index.js': 'dependency',
    'partner-portal/backend/dist/app.js': 'build output',
    'partner-portal/test-results/failure.txt': 'test artifact',
    'partner-portal/playwright-report/index.html': 'test artifact',
    'partner-portal/coverage/index.html': 'test artifact',
    'partner-portal/backend/build/backend.jar': 'build output',
    'partner-portal/.git/config': 'metadata',
  };
  for (const [name, content] of Object.entries(files)) {
    mkdirSync(join(root, name, '..'), { recursive: true });
    writeFileSync(join(root, name), content);
  }
  // Local Git metadata is never part of a committed source tree.
  git(root, 'add', '--force', '.');
  git(root, 'commit', '-m', 'fixture master');
  const sha = git(root, 'rev-parse', 'HEAD');
  git(root, 'update-ref', 'refs/remotes/origin/master', sha);
  return { root, sha };
}

test('workflow_accepts_only_master_push_and_manual_sha_on_staging_runner', () => {
  const config = workflow();
  assert.deepEqual(Object.keys(config.on).sort(), ['push', 'workflow_dispatch']);
  assert.deepEqual(config.on.push.branches, ['master']);
  assert.equal(config.on.workflow_dispatch.inputs.sha.required, true);
  assert.equal(config.on.workflow_dispatch.inputs.sha.type, 'string');
  assert.deepEqual(config.jobs.deploy['runs-on'], ['self-hosted', 'linux', 'staging']);
  assert.equal(config.jobs.deploy.environment, 'staging');
  assert.equal(config.jobs.deploy.needs, 'verify');
  const verifySteps = config.jobs.verify.steps;
  assert.equal(verifySteps.find((entry) => entry.uses?.startsWith('actions/checkout@')).with.ref, '${{ github.sha }}');
  assert.match(verifySteps.map((entry) => entry.run ?? '').join('\n'), /npm run test:e2e/);
  const currentChecks = verifySteps.findIndex((entry) => entry.run?.includes('npm run test:staging-deploy'));
  const historicalCheckout = verifySteps.findIndex((entry) => entry.run?.includes('git checkout --detach'));
  assert(currentChecks >= 0 && currentChecks < historicalCheckout);
  assert.match(config.jobs.deploy.if, /github\.ref == 'refs\/heads\/master'/);
  assert.match(config.jobs.deploy.if, /github\.event_name == 'push'/);
  assert.match(config.jobs.deploy.if, /github\.event_name == 'workflow_dispatch'/);
  assert.equal(config.concurrency.group, 'partner-portal-8088');
  assert.equal(config.concurrency['cancel-in-progress'], false);
  assert.deepEqual(config.permissions, { contents: 'read' });
  assert.equal(verifySteps[0].with['fetch-depth'], 0);
  assert.equal(verifySteps[0].with['persist-credentials'], false);
  assert.equal(config.jobs.deploy.steps.some((entry) => entry.uses?.startsWith('actions/checkout@')), false);
});

test('workflow_rejects_invalid_unknown_and_non_master_sha_before_delivery', (t) => {
  const { root, sha } = repository(t);
  const script = step('select').run;
  const output = join(root, 'output');
  const accepted = shell(script, root, { REQUESTED_SHA: sha, GITHUB_OUTPUT: output });
  assert.equal(accepted.status, 0, accepted.stderr);
  assert.equal(readFileSync(output, 'utf8'), `sha=${sha}\n`);
  git(root, 'tag', '-a', 'annotated', '-m', 'tag object', sha);
  const tagObject = git(root, 'rev-parse', 'refs/tags/annotated');
  git(root, 'checkout', '-b', 'feature');
  writeFileSync(join(root, 'feature.txt'), 'feature only');
  git(root, 'add', 'feature.txt');
  git(root, 'commit', '-m', 'not master');
  for (const requested of [tagObject, 'master', 'f'.repeat(40), `${sha}; touch injected`, git(root, 'rev-parse', 'HEAD')]) {
    rmSync(output, { force: true });
    const rejected = shell(script, root, { REQUESTED_SHA: requested, GITHUB_OUTPUT: output });
    assert.notEqual(rejected.status, 0, `must reject ${requested}`);
    assert.equal(existsSync(output), false);
    assert.equal(existsSync(join(root, 'injected')), false);
  }
});

test('workflow submits only the verified SHA through the restricted runner connection', (t) => {
  const root = mkdtempSync(join(tmpdir(), 'staging-delivery-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const log = join(root, 'ssh-calls');
  writeFileSync(join(root, 'ssh'), '#!/bin/bash\nprintf "%s\\n" "$*" > "$SSH_CALLS"\n', { mode: 0o700 });
  const delivery = step('deliver');
  assert.deepEqual(delivery.env, {
    RELEASE_SHA: '${{ needs.verify.outputs.sha }}',
    RUN_ID: '${{ github.run_id }}',
    RUN_ATTEMPT: '${{ github.run_attempt }}',
  });
  const sha = 'a'.repeat(40);
  const env = { PATH: `${root}:${process.env.PATH}`, SSH_CALLS: log, RUN_ID: '42', RUN_ATTEMPT: '1' };
  const invalid = shell(delivery.run, root, { ...env, RELEASE_SHA: sha + '; false' });
  assert.notEqual(invalid.status, 0);
  assert.equal(existsSync(log), false);
  const result = shell(delivery.run, root, { ...env, RELEASE_SHA: sha });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(readFileSync(log, 'utf8').trim(), '-F /run/portal-deploy/ssh_config portal-8088 release-8088 ' + sha + ' 42 1');
});

test('VM entry point packages only the current master with verified e2e evidence', async (t) => {
  const { root, sha: previous } = repository(t);
  const home = join(root, 'vm-home');
  mkdirSync(home);
  const record = join(home, 'archive-list');
  writeFileSync(join(root, 'partner-portal/deploy/staging/deploy.sh'),
    '#!/bin/bash\nprintf "%s\\n" "$1"\ntar -tzf "$2" > "$ARCHIVE_LIST"\n');
  git(root, 'add', 'partner-portal/deploy/staging/deploy.sh');
  git(root, 'commit', '-m', 'current master');
  const sha = git(root, 'rev-parse', 'HEAD');
  const entry = new URL('../deploy/staging/runner-entry.sh', import.meta.url).pathname;
  const api = spawn(process.execPath, ['--input-type=module', '-e', `
    import http from 'node:http';
    http.createServer((req, res) => {
      const run = req.url.match(/runs\\/(\\d+)/)?.[1];
      const payload = req.url.includes('/jobs')
        ? { jobs: [{ name: 'verify', conclusion: run === '2' ? 'failure' : 'success' }] }
        : { head_sha: process.env.FIXTURE_SHA, head_branch: 'master', run_attempt: 1,
            event: 'push', path: run === '3' ? '.github/workflows/other.yml' : '.github/workflows/deploy-staging.yml' };
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify(payload));
    }).listen(0, '127.0.0.1', function() { console.log(this.address().port); });
  `], { env: { ...process.env, FIXTURE_SHA: sha } });
  t.after(() => api.kill());
  let startupError = '';
  api.stderr.on('data', (chunk) => { startupError += chunk; });
  const [port] = await Promise.race([
    once(api.stdout, 'data'),
    once(api, 'exit').then(([code]) => { throw new Error('Fixture API exited ' + code + ': ' + startupError); }),
  ]);
  const attempt = (command) => spawnSync('bash', [entry], {
    encoding: 'utf8',
    env: { ...process.env, HOME: home, PORTAL_RELEASE_REPOSITORY: root,
      PORTAL_ACTIONS_API_URL: 'http://127.0.0.1:' + String(port).trim(),
      SSH_ORIGINAL_COMMAND: command, ARCHIVE_LIST: record },
  });
  for (const command of ['id', 'release-8088 ' + sha + '; id', 'release-8088 ' + previous + ' 1 1',
    'release-8088 ' + sha + ' 2 1', 'release-8088 ' + sha + ' 3 1']) {
    assert.notEqual(attempt(command).status, 0);
    assert.equal(existsSync(record), false);
  }
  const deployed = attempt('release-8088 ' + sha + ' 1 1');
  assert.equal(deployed.status, 0, deployed.stderr);
  assert.equal(deployed.stdout.trim(), sha);
  const files = readFileSync(record, 'utf8').trim().split('\n').filter((name) => !name.endsWith('/')).sort();
  assert.deepEqual(files, ['.env.example', '.env.staging.example', 'compose.yaml', 'deploy/staging/deploy.sh', 'src/app.js']);
});
