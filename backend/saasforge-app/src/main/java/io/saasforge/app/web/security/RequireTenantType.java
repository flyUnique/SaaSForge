package io.saasforge.app.web.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireTenantType {

    String[] value();

    String errorCode() default "AUTH_TENANT_TYPE_DENIED";

    String message() default "tenant type is not allowed";
}
