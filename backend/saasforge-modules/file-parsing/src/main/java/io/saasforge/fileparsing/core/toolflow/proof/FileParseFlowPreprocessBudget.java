package io.saasforge.fileparsing.core.toolflow.proof;

/** Trusted frozen owner output budget and per-output pixel ceiling; callers may only tighten either limit. */
public record FileParseFlowPreprocessBudget(long maximumOwnerBytes,long maximumOutputPixels) {
    public FileParseFlowPreprocessBudget {
        if(maximumOwnerBytes<1 || maximumOwnerBytes>536870912 || maximumOutputPixels<1 || maximumOutputPixels>100000000)
            throw new IllegalArgumentException("native preprocessing budget exceeds platform limits");
    }
}
