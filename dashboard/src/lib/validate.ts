// Client-side checks that mirror the server (ProjectRequest, ConsumerService). The server stays the authority and
// its message is shown verbatim when it still refuses.
export interface Problem { field: string; message: string }

// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/
const NO_NUL = (v: string) => !v.includes('\0')
// like ConsumerService.forbiddenInName: control, format, line/paragraph separator, surrogate, and any space but ' '
const FORBIDDEN_IN_NAME = /[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}]|(?! )\p{Zs}/u
// like ConsumerService.strip: unicode whitespace is trimmed, but not the line and paragraph separators
const STRIP = /^[^\S\u2028\u2029]+|[^\S\u2028\u2029]+$/g

/** The name as the server will store it. */
export const stripName = (v: string) => v.replace(STRIP, '')

export function validateProject(b: { name: string; repo: string; specPath: string; branch: string }): Problem | null {
  if (!b.name.trim() || b.name.length > 120 || !NO_NUL(b.name)) return { field: 'name', message: 'Name must be 1 to 120 characters, without NUL.' }
  if (b.repo && (b.repo.length > 200 || !/^(?!\.{1,2}\/)[\w.-]+\/(?!\.{1,2}$)[\w.-]+$/.test(b.repo))) return { field: 'repo', message: 'Repository must look like owner/repo.' }
  if (!b.specPath.trim() || b.specPath.length > 300 || !NO_NUL(b.specPath)) return { field: 'specPath', message: 'Spec path must be 1 to 300 characters, without NUL.' }
  if (!b.branch.trim() || b.branch.length > 100 || !NO_NUL(b.branch)) return { field: 'branch', message: 'Default branch must be 1 to 100 characters, without NUL.' }
  return null
}

export function validateConsumer(b: { name: string; ownerEmail: string; description: string }): Problem | null {
  const name = stripName(b.name)
  if (!name || name.length > 120) return { field: 'name', message: 'Name must be 1 to 120 characters.' }
  if (name.includes(',') || FORBIDDEN_IN_NAME.test(name)) return { field: 'name', message: 'Name must not contain a comma, control, invisible or separator characters.' }
  if (b.ownerEmail && (b.ownerEmail.length > 200 || !/^[^@\s]+@[^@\s]+$/.test(b.ownerEmail) || CONTROL.test(b.ownerEmail) || FORBIDDEN_IN_NAME.test(b.ownerEmail))) {
    return { field: 'ownerEmail', message: 'Owner email must look like name@host (at most 200 characters, no control or invisible characters).' }
  }
  if (b.description.length > 2000) return { field: 'description', message: 'Description must be at most 2000 characters.' }
  if (!NO_NUL(b.description)) return { field: 'description', message: 'Description must not contain NUL.' }
  return null
}

export function validateUsage(b: { path: string; direction: string; fields: string[] }): Problem | null {
  if (!b.path.startsWith('/') || b.path.length > 300) return { field: 'path', message: 'Path must start with / and be at most 300 characters.' }
  if (b.fields.length > 100) return { field: 'fields', message: 'At most 100 fields per request.' }
  if (b.fields.some((f) => f.length > 300)) return { field: 'fields', message: 'A field path is at most 300 characters.' }
  if (b.fields.length > 0 && !b.direction) return { field: 'direction', message: 'Direction is required when fields are given.' }
  if (b.fields.length === 0 && b.direction) return { field: 'direction', message: 'Direction needs fields; clear it to register the whole endpoint.' }
  return null
}

export function validateLabel(label: string): Problem | null {
  if (label.includes('\0')) return { field: 'label', message: 'Label must not contain NUL.' }
  if (label.length > 100) return { field: 'label', message: 'Label must be at most 100 characters.' }
  return null
}
