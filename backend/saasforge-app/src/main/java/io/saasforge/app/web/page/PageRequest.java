package io.saasforge.app.web.page;

public record PageRequest(
        int pageNo,
        int pageSize
) {

    public static final int DEFAULT_PAGE_NO = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    public PageRequest {
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("pageSize must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    public static PageRequest of(Integer pageNo, Integer pageSize) {
        return new PageRequest(
                pageNo == null ? DEFAULT_PAGE_NO : pageNo,
                pageSize == null ? DEFAULT_PAGE_SIZE : pageSize
        );
    }

    public long offset() {
        return (long) (pageNo - 1) * pageSize;
    }
}
