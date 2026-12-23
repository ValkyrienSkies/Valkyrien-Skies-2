#!/usr/bin/env bash
# Drive a `git rebase` in the given worktree: conflicts confined to batched-renderer paths take the base's side
# (upstream; the user's rule for batched), anything else stops and is listed for a manual resolution.
#
#   autotest/perf/rebase_step.sh <worktree>
set -uo pipefail
WT="${1:?worktree}"
cd "$WT"
BATCHED='^common/src/main/(java/org/valkyrienskies/mod/common/render/batched/|resources/assets/minecraft/shaders/core/rendertype_ship_batched)'
while [ -d "$(git rev-parse --git-path rebase-merge)" ]; do
    conflicted=$(git diff --name-only --diff-filter=U)
    if [ -n "$conflicted" ]; then
        other=$(echo "$conflicted" | grep -vE "$BATCHED" || true)
        if [ -n "$other" ]; then
            echo "STOP at $(git rev-parse --short REBASE_HEAD 2>/dev/null) $(git log -1 --format=%s REBASE_HEAD 2>/dev/null)"
            echo "$other"
            exit 1
        fi
        for f in $conflicted; do
            if git cat-file -e "HEAD:$f" 2>/dev/null; then
                git checkout --ours -- "$f" && git add -- "$f"
            else
                git rm -q -- "$f"
            fi
            echo "batched -> upstream: $f"
        done
    fi
    before=$(git rev-parse -q --verify REBASE_HEAD || echo none)
    GIT_EDITOR=true git rebase --continue 2>&1 | grep -E "CONFLICT|error|Successfully|empty" || true
    after=$(git rev-parse -q --verify REBASE_HEAD || echo none)
    if [ -d "$(git rev-parse --git-path rebase-merge)" ] && [ "$before" = "$after" ] \
        && [ -z "$(git diff --name-only --diff-filter=U)" ]; then
        echo "STOP: rebase did not advance past $(git rev-parse --short REBASE_HEAD) (empty commit?)"
        exit 1
    fi
done
echo "rebase finished at $(git rev-parse --short HEAD)"
