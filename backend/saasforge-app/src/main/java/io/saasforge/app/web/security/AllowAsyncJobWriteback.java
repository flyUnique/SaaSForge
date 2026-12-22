package io.saasforge.app.web.security;

import io.saasforge.asynctask.core.AsyncJobWritebackOperation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AllowAsyncJobWriteback {

    AsyncJobWritebackOperation value();
}
