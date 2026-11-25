import { build } from 'esbuild';
import { mkdtemp, writeFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// Uses existing tooling, bundles into a temporary directory, and never starts a server.
const directory = await mkdtemp(join(tmpdir(), 'firststep-p28-tests-'));
try {
  const result = await build({
    entryPoints: ['tests/product-management.test.ts'],
    bundle: true, platform: 'node', format: 'esm', target: 'node22', write: false,
  });
  const file = join(directory, 'product-management.test.mjs');
  await writeFile(file, result.outputFiles[0].text);
  // node:test also runs when invoked directly and reports each individual case.
  const run = spawnSync(process.execPath, [file], { stdio: 'inherit' });
  process.exitCode = run.status ?? 1;
} finally {
  await rm(directory, { recursive: true, force: true });
}
