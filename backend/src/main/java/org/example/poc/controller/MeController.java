package org.example.poc.controller;

import java.util.ArrayList;
import java.util.List;

import org.example.poc.security.EventPermissions;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** L'utilisateur connecté, pour le front : son nom et ce qu'il peut faire faire à l'assistant. */
@RestController
@RequestMapping("/api/me")
public class MeController {

    public record CurrentUser(String name, List<String> rights) {
    }

    private final EventPermissions permissions;

    public MeController(EventPermissions permissions) {
        this.permissions = permissions;
    }

    /**
     * 401 si personne n'est connecté (le front propose alors la connexion).
     * Lit aussi le jeton CSRF, ce qui pose le cookie XSRF-TOKEN que le front renverra sur ses POST.
     */
    @GetMapping
    public CurrentUser me(Authentication user, CsrfToken csrf) {
        csrf.getToken();
        List<String> rights = new ArrayList<>(List.of("lire"));
        if (permissions.canCreate(user)) {
            rights.add("créer");
        }
        if (permissions.canModify(user)) {
            rights.addAll(List.of("modifier", "supprimer"));
        }
        return new CurrentUser(user.getName(), List.copyOf(rights));
    }
}
