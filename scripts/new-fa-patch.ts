import { spawnSync } from 'node:child_process'
import { worktreeDir } from './config.js'
import { hasStgitStack, step, success } from './lib.js'

const rawArgs = process.argv.slice(2)
const args = rawArgs[0] === '--' ? rawArgs.slice(1) : rawArgs
if (args.length === 0 || args[0] === '--help' || args[0] === '-h') {
  console.log('Usage: pnpm run new-fa-patch -- <name> [stg new args, e.g. -m "description"]')
  process.exit(args.length === 0 ? 1 : 0)
}

const rawName = args[0]
const extraArgs = args.slice(1)
const cleanName = rawName
  .replace(/^fa__/, '')
  .replace(/^patches\/fa\//, '')
  .replace(/^fa\//, '')
  .replace(/\.patch$/, '')

if (!/^[a-z0-9][a-z0-9._-]*$/i.test(cleanName)) {
  throw new Error(`Invalid FA patch name "${rawName}". Expected flat name like "my-feature" (no "/" or "__").`)
}

if (!await hasStgitStack(worktreeDir, 'inugram')) {
  throw new Error(`No StGit stack found in ${worktreeDir}; run \`pnpm run setup\` first`)
}

const patchName = `fa__${cleanName}`
step(`Creating FA patch ${patchName} in worktree/`)
const result = spawnSync('stg', ['new', patchName, ...extraArgs], {
  cwd: worktreeDir,
  stdio: 'inherit',
})

if (result.status !== 0) {
  process.exit(result.status ?? 1)
}

success(`Created ${patchName}. Next: make edits in worktree/, run \`stg refresh\`, then \`pnpm run export\` -> patches/fa/${cleanName}.patch`)
