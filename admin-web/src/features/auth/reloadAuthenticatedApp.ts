export function reloadAuthenticatedApp(path?: string) {
  const { pathname, search, hash } = window.location;
  if (path && path !== `${pathname}${search}${hash}`) {
    // Do not leave the previous tenant's detail as the immediate Back destination.
    window.location.replace(path);
    return;
  }
  window.location.reload();
}
