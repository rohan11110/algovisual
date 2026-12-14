// Runs a few of the backend's own sample programs through the runner jar (no sandbox: these are
// trusted samples) and saves the results as test fixtures. Build backend-java first (mvn package).
//
//   JAVA_HOME=/path/to/jdk-25 npm run fixtures
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const backend = join(here, '..', '..', 'backend-java');
const out = join(here, '..', 'src', '__fixtures__');
const agent = join(backend, 'agent', 'target', 'dsaviz-agent.jar');
const runner = join(backend, 'runner', 'target', 'dsaviz-runner.jar');
const SAMPLES = ['BstInsert', 'LinkedListReverse', 'GraphBfs', 'MatrixSpiral', 'FibRecursive', 'WordFrequency', 'UncaughtException', 'CompileErrorSample'];

for (const jar of [agent, runner]) {
  if (!existsSync(jar)) throw new Error(`${jar} is missing: run "mvn -q package -DskipTests" in backend-java`);
}
const javaHome = process.env.JAVA_HOME ?? '/opt/homebrew/opt/openjdk@25';
const java = join(javaHome, 'bin', 'java');
mkdirSync(out, { recursive: true });

for (const name of SAMPLES) {
  const dir = join(backend, 'samples', 'programs');
  const code = readFileSync(join(dir, `${name}.java`), 'utf8');
  const stdinFile = join(dir, `${name}.stdin`);
  const stdin = existsSync(stdinFile) ? readFileSync(stdinFile, 'utf8') : '';
  const json = execFileSync(java, ['-Xlog:disable', '-jar', runner, '--agent', agent], {
    input: JSON.stringify({ code, stdin }),
    maxBuffer: 64 * 1024 * 1024,
  });
  const result = JSON.parse(json.toString('utf8'));
  writeFileSync(join(out, `${name}.json`), JSON.stringify(result));
  console.log(`${name}: ${result.status}, ${result.events.length} events`);
}
