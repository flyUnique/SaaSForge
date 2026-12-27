import { listMcpServers, type McpServer } from '../../shared/api/mcpServerApi';

// The catalog orders by code using the database collation. A client-side sort cannot tell us the page.
// Only an explicit lookup walks additional pages and it never follows a growing page count indefinitely.
export async function findMcpServerPage(
  matches: (server: McpServer) => boolean,
  pageSize: number,
  signal: AbortSignal
) {
  const first = await listMcpServers({ pageNo: 1, pageSize }, signal);
  let page = first;
  for (let pageNo = 1; ; pageNo++) {
    signal.throwIfAborted();
    if (page.pageNo !== pageNo) throw new Error('Server 列表页码不一致');
    const server = page.items.find(matches);
    if (server) return { page, server };
    if (!page.hasNext || pageNo >= first.totalPages) return { page: first };
    page = await listMcpServers({ pageNo: pageNo + 1, pageSize }, signal);
  }
}
