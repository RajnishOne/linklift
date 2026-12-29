---
name: close-issue-with-thanks
description: Use when a LinkLift GitHub issue has been fixed and is ready to close. Posts a closing comment (what was fixed, where it ships, plus a polite support/donation note with GitHub Sponsors, Ko-fi, Buy Me a Coffee and Patreon links) and then closes the issue.
---

# Close issue with thanks

Run after a fix for an issue is merged (or at least a PR is open and linked). One comment per issue, then close.

## Steps

1. Identify the issue number and the fix: PR number, merge commit, and release version if known (`gh pr view`, `git log`, `release.md`).
2. Check the issue has not already been closed and has not already received this comment:
   `gh issue view <N> --json state,comments --jq '{state, donation: ([.comments[].body | contains("github.com/sponsors/RajnishOne")] | any)}'`
   Skip if state is `CLOSED` or the donation note is already present.
3. Write the comment from the template below. Fill in the fix summary in 1-3 plain sentences. Never invent a release version: if unknown, say "will be available in the next release".
4. Show the user the final comment text and ask for confirmation before posting. Posting is public and not reversible without leaving a trace.
5. On confirmation:
   - `gh issue comment <N> --body-file <tmpfile>`
   - `gh issue close <N> --reason completed`
6. Report the issue URL and what was posted.

Batch mode: when asked to close several issues, repeat steps 1-3 for each, show all comments together, confirm once, then post and close each.

## Comment template

```markdown
Thanks for reporting this, @<reporter>!

This is fixed in #<PR> and will ship in <version / the next release>.

**What changed:** <1-3 sentence summary of the fix>

If this still happens after updating, please reopen the issue with the app version and steps to reproduce.

---

LinkLift is free and open source, built and maintained in my spare time. Fixes like this take real development time and effort. If the app is useful to you, please consider supporting it:

- GitHub Sponsors: https://github.com/sponsors/RajnishOne
- Ko-fi: https://ko-fi.com/rajnishone
- Buy Me a Coffee: https://buymeacoffee.com/rajnishone
- Patreon: https://www.patreon.com/c/bluematterdev

No pressure at all. Thank you for using LinkLift and for helping make it better.
```

## Rules

- Mention the reporter with `@login` only for the real issue author (`gh issue view <N> --json author --jq .author.login`). Skip the mention if the author is `RajnishOne`.
- Keep the support note identical across issues. Do not add guilt, urgency or perks.
- Do not post on issues closed as `not planned`, duplicates or invalid. Use a plain comment there, no donation note.
- Links come from `.github/FUNDING.yml`. If it changes, update the template.
