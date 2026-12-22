package io.saasforge.security;

public interface AppContextResolver {

    AppContext requireAppContext(Long appId);
}
