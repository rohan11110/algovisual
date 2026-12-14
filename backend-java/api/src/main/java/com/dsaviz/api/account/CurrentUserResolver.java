package com.dsaviz.api.account;

import com.dsaviz.api.AlgotrackProperties;
import com.dsaviz.api.ApiException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Optional;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** Supplies the signed-in {@link AuthUser} to controller methods, or answers 401. */
@Component
public class CurrentUserResolver implements HandlerMethodArgumentResolver {

    private final SessionStore sessions;
    private final String cookieName;
    private final Clock clock = Clock.systemUTC();

    public CurrentUserResolver(SessionStore sessions, AlgotrackProperties props) {
        this.sessions = sessions;
        this.cookieName = props.session().cookieName();
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == AuthUser.class;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mav, NativeWebRequest web,
            WebDataBinderFactory binders) {
        HttpServletRequest req = web.getNativeRequest(HttpServletRequest.class);
        return current(req).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "not_signed_in", "sign in first"));
    }

    public Optional<AuthUser> current(HttpServletRequest req) {
        return token(req).flatMap(t -> sessions.user(t, clock.instant()));
    }

    Optional<String> token(HttpServletRequest req) {
        if (req == null || req.getCookies() == null) return Optional.empty();
        for (Cookie c : req.getCookies()) if (cookieName.equals(c.getName())) return Optional.of(c.getValue());
        return Optional.empty();
    }
}
