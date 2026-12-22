package io.saasforge.iam.core.directory;

public record DirectorySyncCounts(long created, long updated, long unchanged, long departed, long conflict, long failed) {
    public DirectorySyncCounts {
        if (created < 0 || updated < 0 || unchanged < 0 || departed < 0 || conflict < 0 || failed < 0) {
            throw new IllegalArgumentException("Directory counts must be nonnegative");
        }
    }
    public static DirectorySyncCounts empty() { return new DirectorySyncCounts(0, 0, 0, 0, 0, 0); }
    public long processed() { return Math.addExact(Math.addExact(Math.addExact(created, updated), Math.addExact(unchanged, departed)), Math.addExact(conflict, failed)); }
    public DirectorySyncCounts add(DirectoryImportResult.Outcome outcome) {
        return new DirectorySyncCounts(created + (outcome == DirectoryImportResult.Outcome.CREATED ? 1 : 0),
                updated + (outcome == DirectoryImportResult.Outcome.UPDATED ? 1 : 0),
                unchanged + (outcome == DirectoryImportResult.Outcome.UNCHANGED ? 1 : 0),
                departed + (outcome == DirectoryImportResult.Outcome.DEPARTED ? 1 : 0),
                conflict + (outcome == DirectoryImportResult.Outcome.CONFLICT ? 1 : 0),
                failed + (outcome == DirectoryImportResult.Outcome.FAILED ? 1 : 0));
    }
}
