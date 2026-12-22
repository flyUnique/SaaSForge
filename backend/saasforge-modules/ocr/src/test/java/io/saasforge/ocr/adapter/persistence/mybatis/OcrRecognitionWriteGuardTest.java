package io.saasforge.ocr.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.domain.OcrRecognitionType;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrRecognitionWriteGuardTest {
    @Test
    void acceptedExecutionProfileCannotBeReplacedDuringAnyRecognitionUpdate() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "ocr-profile-test"), OcrRecognitionEntity.class);
        OcrRecognitionMapper mapper = mock(OcrRecognitionMapper.class);
        var existing = new OcrRecognitionEntity();
        existing.executionProfilePayload = "{\"digest\":\"accepted\"}";
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(existing);
        when(mapper.update(any(OcrRecognitionEntity.class), any(Wrapper.class))).thenReturn(1);
        var changed = new OcrRecognition(1L, 10L, 2L, 3L, "FILE", OcrRecognitionType.GENERAL_TEXT,
                "local", "key", null, "{}", null, null, Instant.EPOCH, null, Instant.EPOCH, 0L, null,
                "{\"digest\":\"changed\"}");
        assertThatThrownBy(() -> new MybatisPlusOcrRecognitionRepository(mapper).save(changed))
                .isInstanceOf(IllegalStateException.class).hasMessage("OCR accepted execution profile cannot change");
    }

    @Test
    void jsonbPropertyOrderingDoesNotPreventLinkingTheAcceptedTask() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "ocr-profile-order-test"), OcrRecognitionEntity.class);
        OcrRecognitionMapper mapper = mock(OcrRecognitionMapper.class);
        var existing = new OcrRecognitionEntity();
        existing.executionProfilePayload = "{\"digest\":\"accepted\",\"code\":\"text\"}";
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(existing);
        when(mapper.update(any(OcrRecognitionEntity.class), any(Wrapper.class))).thenReturn(1);
        var accepted = new OcrRecognition(1L, 10L, 2L, 3L, "FILE", OcrRecognitionType.GENERAL_TEXT,
                "local", "key", null, "{}", null, null, Instant.EPOCH, null, Instant.EPOCH, 0L, null,
                "{\"code\":\"text\",\"digest\":\"accepted\"}");
        org.assertj.core.api.Assertions.assertThatCode(() -> new MybatisPlusOcrRecognitionRepository(mapper).save(accepted)).doesNotThrowAnyException();
    }

    @Test
    void missingUpdateCannotSilentlyAcceptAnUnlinkedTask() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "ocr-test"), OcrRecognitionEntity.class);
        OcrRecognitionMapper mapper = mock(OcrRecognitionMapper.class);
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(new OcrRecognitionEntity());
        when(mapper.update(any(OcrRecognitionEntity.class), any(Wrapper.class))).thenReturn(0);
        var recognition = new OcrRecognition(1L, 10L, 2L, 3L, "FILE", OcrRecognitionType.GENERAL_TEXT,
                null, "key", null, "{}", null, null, Instant.EPOCH, null, Instant.EPOCH, 0L);
        assertThatThrownBy(() -> new MybatisPlusOcrRecognitionRepository(mapper).save(recognition))
                .isInstanceOf(IllegalStateException.class).hasMessage("OCR recognition update did not persist");
    }

    @Test
    void submissionLockCannotRunWithoutAnApplicationTransaction() {
        OcrRecognitionMapper mapper = mock(OcrRecognitionMapper.class);
        assertThatThrownBy(() -> new MybatisPlusOcrRecognitionRepository(mapper).lockSubmission(10L, 2L, "key"))
                .isInstanceOf(IllegalStateException.class).hasMessage("OCR submission locking requires a transaction");
    }
}
