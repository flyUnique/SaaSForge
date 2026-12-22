const encodedPrefix = 'fwkey0';

export function cozeWorkflowNodeId(nodeKey: string): string {
  if (nodeKey !== 'root' && !nodeKey.startsWith(encodedPrefix) && /^[a-z0-9]+$/i.test(nodeKey)) return nodeKey;

  let encoded = encodedPrefix;
  for (let index = 0; index < nodeKey.length; index += 1) {
    encoded += nodeKey.charCodeAt(index).toString(16).padStart(4, '0');
  }
  return encoded;
}

export function cozeWorkflowNodeKey(nodeId: string): string {
  if (!nodeId.startsWith(encodedPrefix)) return nodeId;
  const encoded = nodeId.slice(encodedPrefix.length);
  if (!/^(?:[a-f0-9]{4})+$/.test(encoded)) return nodeId;
  return (encoded.match(/.{4}/g) ?? []).map(value => String.fromCharCode(Number.parseInt(value, 16))).join('');
}
