import fs from 'node:fs/promises'
import { relative } from 'node:path'
import { parallelMap } from '@fuman/utils'
import { chalk } from 'zx'
import { type PatchRoot, patchRoots, rootDir, worktreeDir } from '../config.js'
import {
  generateStablePatchFromCommit,
  getAllPatchCommitIds,
  getAppliedPatchNames,
  listAllExportedPatchFiles,
  parsePatchName,
  readRootSeries,
} from '../lib.js'

if (process.env.SKIP_PATCH_CHECK) {
  process.exit(0)
}

const [applied, commitIds] = await Promise.all([
  getAppliedPatchNames(worktreeDir),
  getAllPatchCommitIds(worktreeDir),
])
const expected = new Map<string, { root: PatchRoot, patchName: string, commitId: string, filePath: string, seriesEntry: string }>() // displayPath -> info
for (const name of applied) {
  const commitId = commitIds.get(name)
  if (!commitId) throw new Error(`No commit id for applied patch ${name}`)
  const parsed = parsePatchName(name)
  expected.set(parsed.displayPath, {
    root: parsed.root,
    patchName: name,
    commitId,
    filePath: parsed.filePath,
    seriesEntry: parsed.seriesEntry,
  })
}

const exportedFiles = await listAllExportedPatchFiles()
const exportedPaths = new Set(exportedFiles.map(f => f.displayPath))

const missing: string[] = []
const orphaned: string[] = []
const drifted: string[] = []
const seriesDrifted: string[] = []

const checks = await parallelMap(
  [...expected],
  async ([displayPath, { patchName, commitId, filePath }]): Promise<{ kind: 'missing' | 'drift' | 'ok', displayPath: string, patchName: string }> => {
    if (!exportedPaths.has(displayPath)) {
      return { kind: 'missing', displayPath, patchName }
    }
    const [actual, stable] = await Promise.all([
      fs.readFile(filePath, 'utf8'),
      generateStablePatchFromCommit(worktreeDir, commitId),
    ])
    return { kind: actual === stable ? 'ok' : 'drift', displayPath, patchName }
  },
)

for (const r of checks) {
  if (r.kind === 'missing') missing.push(`${r.patchName} (expected ${r.displayPath})`)
  else if (r.kind === 'drift') drifted.push(`${r.patchName} (${r.displayPath})`)
}

for (const displayPath of exportedPaths) {
  if (!expected.has(displayPath)) {
    orphaned.push(displayPath)
  }
}

for (const root of patchRoots) {
  const actualEntries = (await readRootSeries(root)).map(it => it.entry)
  const expectedEntries = [...expected.values()]
    .filter(it => it.root === root)
    .map(it => it.seriesEntry)
  if (actualEntries.length !== expectedEntries.length || actualEntries.some((v, i) => v !== expectedEntries[i])) {
    seriesDrifted.push(relative(rootDir, root.seriesFile).replaceAll('\\', '/'))
  }
}

if (missing.length === 0 && orphaned.length === 0 && drifted.length === 0 && seriesDrifted.length === 0) {
  process.exit(0)
}

function print(label: string, items: string[]) {
  if (items.length === 0) return
  console.error(chalk.red(`${label}:`))
  for (const item of items) console.error(`  - ${item}`)
}

console.error(chalk.red('exported patches are out of sync with the stgit stack:'))
print('missing from patch roots', missing)
print('not in stgit stack', orphaned)
print('content drift', drifted)
print('series out of sync', seriesDrifted)
console.error()
console.error(chalk.yellow('hint: run `pnpm export` to refresh,'))
console.error(chalk.yellow('      or skip this check entirely via --no-verify'))
process.exit(1)
