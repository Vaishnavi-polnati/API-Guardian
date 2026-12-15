# GitHub setup

## 1. Publish the CLI jar

Push a tag such as `v0.1.0`. `.github/workflows/release.yml` builds the project and attaches
`api-guardian-cli.jar` to the GitHub release.

## 2. Add the check to the API repository

Copy `.github/workflows/api-guardian-check.yml` to the repository that owns `openapi.yaml`, and replace `OWNER`
with the account that published the release. The workflow:

1. runs only when `openapi.yaml` changes in a pull request,
2. reads the base spec with `git show origin/<base branch>:openapi.yaml`,
3. runs `diff ... --format markdown --fail-on breaking`,
4. creates the PR comment, or **updates** the earlier one (found by the `<!-- api-guardian -->` marker),
5. fails the job when breaking changes were found.

Different spec path or threshold: edit `paths:` and the `diff` command. For consumer impact, commit a
`consumers.yml` and add `--consumers consumers.yml`.

## 3. Make it block merges

Repository Settings, Branches, add a rule for `main`, enable **Require status checks to pass**, and select the
`check` job of the **API Guardian** workflow.

## Notes

- If the PR adds `openapi.yaml` for the first time, `git show` fails because there is no base spec; the job fails
  clearly instead of passing.
- The workflow needs `pull-requests: write` only to post the comment.
