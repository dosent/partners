import assert from 'node:assert/strict';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import test from 'node:test';

const script = new URL('../deploy/staging/deploy.sh', import.meta.url).pathname;
const previous = 'a'.repeat(40);
const revision = 'b'.repeat(40);
const services = ['frontend', 'backend', 'mcp'];

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'portal-8088-deploy-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const bin = join(root, 'bin');
  const home = join(root, 'home');
  const runtime = join(home, '.config/partner-portal/runtime-8088');
  const currentRelease = join(runtime, 'releases', previous);
  const currentConfig = join(runtime, 'configs', previous + '.json');
  const nextConfig = join(runtime, 'configs', revision + '.json');
  for (const dir of [bin, currentRelease, join(runtime, 'configs')]) mkdirSync(dir, { recursive: true });
  const config = {
    name: 'par-1-diagnostic',
    services: Object.fromEntries(services.map((name) => [name, {
      image: 'partner-portal-8088-' + name + ':' + previous,
      environment: { FIXTURE: 'never-print-this' },
      networks: { default: {} },
    }])),
    networks: { default: { external: true, name: 'par-1-diagnostic_default' } },
  };
  config.services.frontend.ports = [{ published: '8088', target: 80, protocol: 'tcp' }];
  writeFileSync(currentConfig, JSON.stringify(config), { mode: 0o600 });
  const payload = join(root, 'payload');
  for (const dir of [payload, join(payload, 'backend'), join(payload, 'mcp-server')]) {
    mkdirSync(dir);
    writeFileSync(join(dir, 'Dockerfile'), 'FROM scratch\n');
  }
  const archive = join(root, 'release.tar.gz');
  assert.equal(spawnSync('tar', ['-czf', archive, '-C', payload, '.']).status, 0);
  const log = join(root, 'docker.log');
  writeFileSync(join(bin, 'docker'), `#!/bin/bash
printf '%s\\n' "$*" >> "$CALL_LOG"
case " $* " in
  *" inspect "*) printf '%s\\n%s\\n' "$CURRENT_CONFIG" "$CURRENT_RELEASE" ;;
  *" up "*) if [[ -n $INTERRUPT_NEW && "$*" == *"$NEXT_CONFIG"* ]]; then kill -TERM "$PPID"; fi
    echo 'never-print-this application output'; [[ -z $FAIL_NEW || "$*" != *"$NEXT_CONFIG"* ]] ;;
esac
`, { mode: 0o755 });
  writeFileSync(join(bin, 'curl'), `#!/bin/bash
case "${'${!#}'}" in
  http://127.0.0.1:8088/*) ;;
  https://vm-neshin-test.simbirsoft:8088/*)
    [[ " $* " == *" --resolve vm-neshin-test.simbirsoft:8088:127.0.0.1 "* &&
       " $* " == *" --cacert $HOME/.config/partner-portal/runtime-8088/tls/ca.crt "* &&
       " $* " != *" --insecure "* ]] || exit 1 ;;
  *) exit 1 ;;
esac
case "${'${!#}'}" in
  */api/v1/auth/staff/session) printf 401 ;;
  */) printf 200 ;;
  *) exit 1 ;;
esac
`, { mode: 0o755 });
  return { root, config, currentConfig, nextConfig,
    calls: () => existsSync(log) ? readFileSync(log, 'utf8') : '',
    run: (sha = revision, extra = {}, file = archive) => spawnSync('bash', [script, sha, file], {
      encoding: 'utf8', env: { ...process.env, HOME: home, PATH: bin + ':' + process.env.PATH,
        CALL_LOG: log, CURRENT_CONFIG: currentConfig, CURRENT_RELEASE: currentRelease, NEXT_CONFIG: nextConfig, ...extra },
    }),
  };
}

test('updates only the three 8088 application services and preserves runtime settings', (t) => {
  const f = fixture(t);
  const result = f.run();
  assert.equal(result.status, 0, result.stderr);
  const config = JSON.parse(readFileSync(f.nextConfig, 'utf8'));
  for (const name of services) f.config.services[name].image = 'partner-portal-8088-' + name + ':' + revision;
  assert.deepEqual(config, f.config);
  const activations = f.calls().split('\n').filter((line) => line.includes(' up '));
  assert.equal(activations.length, 2);
  assert.match(activations[0], /--project-name par-1-diagnostic .* up --no-build --no-deps --detach --wait --wait-timeout 120 backend$/);
  assert.match(activations[1], /--project-name par-1-diagnostic .* up --no-build --no-deps --detach --wait --wait-timeout 120 frontend mcp$/);
  assert.doesNotMatch(f.calls(), /\b(down|prune|logs|rm)\b|partner-portal-staging/);
  assert.doesNotMatch(result.stdout + result.stderr, /never-print-this/);
});

test('accepts a healthy 8088 release in landing mode with partner access disabled', (t) => {
  const f = fixture(t);
  const result = f.run(revision, { PORTAL_MODE: 'LANDING' });
  assert.equal(result.status, 0, result.stderr);
});

test('deploys an HTTPS runtime with certificate verification', (t) => {
  const f = fixture(t);
  f.config.services.frontend.ports[0].target = 443;
  writeFileSync(f.currentConfig, JSON.stringify(f.config));
  const result = f.run();
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(JSON.parse(readFileSync(f.nextConfig, 'utf8')).services.frontend.ports,
    f.config.services.frontend.ports);
});

test('restores the previous Compose config when the release fails to start', (t) => {
  const f = fixture(t);
  const result = f.run(revision, { FAIL_NEW: '1' });
  assert.notEqual(result.status, 0);
  const activations = f.calls().split('\n').filter((line) => line.includes(' up '));
  assert.equal(activations.length, 3);
  assert(activations[0].includes(f.nextConfig));
  assert(activations[1].includes(f.currentConfig) && activations[1].endsWith(' backend'));
  assert(activations[2].includes(f.currentConfig) && activations[2].endsWith(' frontend mcp'));
  assert.doesNotMatch(result.stdout + result.stderr, /never-print-this/);
});

test('restores the previous release if activation is terminated', (t) => {
  const f = fixture(t);
  const result = f.run(revision, { INTERRUPT_NEW: '1' });
  assert.equal(result.status, 143);
  const activations = f.calls().split('\n').filter((line) => line.includes(' up '));
  assert.equal(activations.length, 3);
  assert(activations[1].includes(f.currentConfig) && activations[1].endsWith(' backend'));
  assert(activations[2].includes(f.currentConfig) && activations[2].endsWith(' frontend mcp'));
});

test('waits for all services on a retry of the active SHA', (t) => {
  const f = fixture(t);
  assert.equal(f.run(previous).status, 0);
  assert.match(f.calls(), / up .*--wait.*backend\n.* up .*--wait.*frontend mcp/);
  assert.doesNotMatch(f.calls(), / build /);
});

test('rejects a runtime configuration that would update a storage service', (t) => {
  const f = fixture(t);
  f.config.services.postgres = { image: 'postgres' };
  writeFileSync(f.currentConfig, JSON.stringify(f.config));
  assert.notEqual(f.run().status, 0);
  assert.doesNotMatch(f.calls(), / (build|up) /);
});

test('rejects runtime config permissions broader than 0600', (t) => {
  const f = fixture(t);
  chmodSync(f.currentConfig, 0o644);
  assert.notEqual(f.run().status, 0);
  assert.doesNotMatch(f.calls(), / (build|up) /);
});

test('rejects invalid SHAs before calling Docker', (t) => {
  const f = fixture(t);
  assert.notEqual(f.run('../../escape').status, 0);
  assert.equal(f.calls(), '');
});

test('rejects archive traversal before building images', (t) => {
  const f = fixture(t);
  const malicious = join(f.root, 'malicious.tar');
  assert.equal(spawnSync('python3', ['-c', `import tarfile,io,sys
with tarfile.open(sys.argv[1], 'w') as t:
 m=tarfile.TarInfo('../escape'); m.size=1; t.addfile(m,io.BytesIO(b'x'))`, malicious]).status, 0);
  assert.notEqual(f.run(revision, {}, malicious).status, 0);
  assert.doesNotMatch(f.calls(), / (build|up) /);
});
