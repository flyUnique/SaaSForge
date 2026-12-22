export const DEFAULT_PAGE_NO = 1;
export const DEFAULT_PAGE_SIZE = 20;
export const MAX_PAGE_SIZE = 100;

export type PageQuery = {
  pageNo: number;
  pageSize: number;
};

export const DEFAULT_PAGE_QUERY: PageQuery = {
  pageNo: DEFAULT_PAGE_NO,
  pageSize: DEFAULT_PAGE_SIZE
};

export type PageResult<T> = {
  items: T[];
  total: number;
  pageNo: number;
  pageSize: number;
  totalPages: number;
  hasNext: boolean;
};
