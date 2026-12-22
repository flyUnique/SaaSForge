package io.saasforge.ocr.domain;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrNativeRecognitionCallTest {
    private static final String HASH="a".repeat(64);
    private static OcrNativeRecognitionCall call(long app,Instant deadline) {
        return new OcrNativeRecognitionCall(7L,app,"native-call:exact",HASH,deadline,
                new OcrNativeRecognitionCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYS_USER,8L)),
                new OcrNativeRecognitionCall.Source("actual-source",HASH,"image/png",100,200),
                new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,new OcrExecutionProfile(10L,"text-primary","registered-1","local",Map.of(),null),HASH));
    }
    @Test void exactNativePlanIncludesSourceRouteCallerAndOriginalDeadline() {
        var deadline=Instant.parse("2026-10-31T00:00:00.123456789Z");var first=call(10,deadline);
        assertThat(first.deadline()).isEqualTo(Instant.parse("2026-10-31T00:00:00.123456Z"));
        assertThat(first.digest()).isEqualTo(call(10,deadline).digest()).isNotEqualTo(call(10,deadline.plusSeconds(1)).digest());
        assertThat(first.target().bindingDigest()).hasSize(64);assertThat(first.origin().requestedBy().actorId()).isEqualTo(8L);
    }
    @Test void anotherAppsProfileCannotBeFrozenIntoANativeCall() {
        assertThatThrownBy(() -> call(20,Instant.parse("2026-10-31T00:00:00Z"))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void noInventedSystemIdOrPartialSourceDimensionsAreAccepted() {
        assertThatThrownBy(() -> new OcrNativeRecognitionCall.Source("actual",HASH,"image/png",100,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrNativeRecognitionCall.Origin(901L,0,"async-job:901",new AsyncJobRequester(PrincipalType.SYSTEM,null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.SYSTEM,0L)).isInstanceOf(IllegalArgumentException.class);
    }
}
