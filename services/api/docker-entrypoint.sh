#!/bin/sh
# ModelTrial API entrypoint.
#
# Two idempotent preparations run here before the JVM starts.
#
# 1. Git ownership. The repositories the engine works on are bind-mounted from
#    the host, so inside the container they can appear owned by a different
#    uid. git then refuses them as "dubious ownership" and every worktree
#    operation fails before it starts. This container is a single-purpose
#    sandbox whose repository access is already constrained to
#    MODELTRIAL_ALLOWED_REPO_ROOTS, so trusting directories for this one
#    service account is the right trade here -- and only here.
#
# 2. The bundled fixture repository. fixtures/sample-repo ships as plain files
#    because a nested .git inside the ModelTrial repository cannot be
#    committed, but `git worktree add` needs a repository to clone from. When
#    .git is missing we create one and make a single baseline commit, so the
#    documented quick start ("/repos/sample-repo") works with no manual setup
#    step. If the mount is not writable, this is a warning rather than a
#    crash: the API still starts, and an experiment against the fixture then
#    fails with the real, specific error instead of the container refusing to
#    boot.
set -u

# A config write can only fail if the home directory is unusable; the API is
# still worth starting in that case.
git config --global --add safe.directory '*' >/dev/null 2>&1 || true

FIXTURE_REPO="${MODELTRIAL_FIXTURE_REPO:-/repos/sample-repo}"

prepare_fixture() {
    [ -d "$FIXTURE_REPO" ] || return 0

    if [ ! -e "$FIXTURE_REPO/.git" ]; then
        echo "Preparing fixture repository at $FIXTURE_REPO"
        if ! git -C "$FIXTURE_REPO" init -q; then
            echo "warning: could not initialise $FIXTURE_REPO" \
                 "(mount not writable by this user?); experiments against it" \
                 "will be refused until it is a Git repository." >&2
            return 0
        fi
    fi

    # An interrupted earlier attempt can leave a repository with no commit;
    # worktree creation would then fail on an unborn HEAD.
    if ! git -C "$FIXTURE_REPO" rev-parse --verify -q HEAD >/dev/null 2>&1; then
        git -C "$FIXTURE_REPO" add -A || return 0
        git -C "$FIXTURE_REPO" \
            -c user.email=fixture@modeltrial.local \
            -c user.name="ModelTrial fixture" \
            commit -q -m "fixture baseline" || true
        echo "Fixture repository baseline committed at $FIXTURE_REPO"
    fi
}

prepare_fixture

# Unquoted on purpose: JAVA_OPTS is a whitespace-separated option list, the
# same convention the image has always used.
exec java ${JAVA_OPTS:-} -jar /app/app.jar
