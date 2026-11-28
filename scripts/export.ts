import { createHash } from 'node:crypto'
import fs from 'node:fs/promises'
import { dirname, relative, resolve } from 'node:path'
import { parallelMap } from '@fuman/utils'
import { patchRoots, rootDir, worktreeDir } from './config.js'
import {
  cd,
  ensureDir,
  generateStablePatchFromCommit,
  getAllPatchCommitIds,
  getAppliedPatchNames,
  listPatchFilesInRoot,
  parsePatchName,
  resolveFromRoot,
  step,
  success,
  warn,
  writeRootSeries,
} from './lib.js'

interface CacheEntry {
  commitId: string
  hash: string
}

function hashPatch(patch: string) {
  return createHash('sha1').update(patch).digest('hex')
}

const repoDir = resolveFromRoot(process.argv[2], worktreeDir)

const dirty = (await cd(repoDir)`git status --porcelain`).stdout.trim()
if (dirty) {
  warn(`Worktree has uncommitted changes:\n${dirty}`)
}

const cacheFile = (await cd(repoDir)`git rev-parse --path-format=absolute --git-path inu-export-cache.json`).stdout.trim()
const cache: Record<string, CacheEntry> = JSON.parse(await fs.readFile(cacheFile, 'utf8').catch(() => '{}'))
const nextCache: Record<string, CacheEntry> = {}

const [patchNames, commitIds] = await Promise.all([
  getAppliedPatchNames(repoDir),
  getAllPatchCommitIds(repoDir),
])

let regenerated = 0
const exported = await parallelMap(patchNames, async (patchName) => {
  const commitId = commitIds.get(patchName)
  if (!commitId) throw new Error(`No commit id for applied patch ${patchName}`)

  const parsed = parsePatchName(patchName)
  const targetFile = parsed.filePath
  const current = await fs.readFile(targetFile, 'utf8').catch(() => null)
  const cached = cache[patchName]

  let patch = current
  if (patch === null || cached?.commitId !== commitId || cached.hash !== hashPatch(patch)) {
    step(`Exporting ${patchName} -> ${parsed.displayPath}`)
    patch = await generateStablePatchFromCommit(repoDir, commitId)
    regenerated++
    if (patch !== current) {
      await ensureDir(dirname(targetFile))
      await fs.writeFile(targetFile, patch)
    }
  }

  if (!patch.includes('\ndiff --git ')) {
    warn(`Patch ${patchName} is empty`)
  }

  nextCache[patchName] = { commitId, hash: hashPatch(patch) }
  return { root: parsed.root, seriesEntry: parsed.seriesEntry, targetFile: resolve(targetFile), patchName }
})

const rootOrder = new Map(patchRoots.map((root, index) => [root, index]))
let maxRootIdx = -1
for (const item of exported) {
  const idx = rootOrder.get(item.root) ?? 0
  if (idx < maxRootIdx) {
    warn(`Patch ${item.patchName} (${item.root.name}) is stacked after a later patch root; expected order: ${patchRoots.map(r => r.name).join(' -> ')}`)
  }
  maxRootIdx = Math.max(maxRootIdx, idx)
}

const targetFiles = new Set(exported.map(it => it.targetFile))
for (const root of patchRoots) {
  for (const file of await listPatchFilesInRoot(root)) {
    if (!targetFiles.has(resolve(file))) {
      step(`Removing stale ${relative(rootDir, file)}`)
      await fs.unlink(file)
    }
  }
}

for (const root of patchRoots) {
  const entries = exported.filter(it => it.root === root).map(it => it.seriesEntry)
  await writeRootSeries(root, entries)
}
await fs.writeFile(cacheFile, JSON.stringify(nextCache))

// warn again because it might get lost in logs
if (dirty) {
  warn(`Worktree has uncommitted changes:\n${dirty}`)
}

success(`Exported ${exported.length} ${exported.length === 1 ? 'patch' : 'patches'} (${regenerated} regenerated)`)
