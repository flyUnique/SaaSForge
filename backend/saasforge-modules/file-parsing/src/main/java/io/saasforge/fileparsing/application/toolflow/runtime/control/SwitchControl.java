package io.saasforge.fileparsing.application.toolflow.runtime.control;

import java.util.Map;

public final class SwitchControl {
    public String select(Map<String,Boolean> matches,String defaultCode) {
        var selected=matches.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        if(selected.size()>1)throw new IllegalArgumentException("FLOW_BRANCH_AMBIGUOUS");
        return selected.isEmpty()?defaultCode:selected.getFirst();
    }
}
