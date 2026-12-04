package com.quiz.common;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/** Lets a module add to the API security chain (Google sign-in adds OAuth2 login only when it is configured). */
public interface SecurityExtension {

    void apply(HttpSecurity http) throws Exception;
}
