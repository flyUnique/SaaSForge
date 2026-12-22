package io.saasforge.app.web.security;

import io.saasforge.security.AuthenticationMethod;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AllowAuthenticationMethods {

    AuthenticationMethod[] value();
}
