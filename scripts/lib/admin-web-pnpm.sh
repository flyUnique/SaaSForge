# Corepack reads packageManager from the working directory. Run PNPM_CMD inside admin-web.
resolve_pnpm() {
    if command -v corepack >/dev/null 2>&1; then
        PNPM_CMD=(corepack pnpm)
    elif command -v pnpm >/dev/null 2>&1; then
        PNPM_CMD=(pnpm)
    else
        printf 'corepack or pnpm is required.\n' >&2
        return 1
    fi
}
