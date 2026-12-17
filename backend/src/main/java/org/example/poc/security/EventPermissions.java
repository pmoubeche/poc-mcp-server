package org.example.poc.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Qui a le droit de faire quoi sur les événements : la règle n'est écrite qu'ici.
 * <ul>
 *   <li>{@code EventService} l'applique à chaque appel ({@code @PreAuthorize}) : quel que soit le chemin
 *       (API, action confirmée dans le chat, futur écran d'administration), le service refuse.</li>
 *   <li>Les outils de l'assistant la consultent dès la proposition, pour ne pas faire confirmer à
 *       l'utilisateur une action qui échouera.</li>
 * </ul>
 * Mêmes droits qu'event-finder : créer = tout utilisateur connecté, modifier et supprimer = ADMIN.
 */
// MOCK-CIBLE:comptes — RIEN À CHANGER ici si les nouveaux comptes gardent les rôles USER et ADMIN (ROLE_USER,
// ROLE_ADMIN). Bloc principal : backend/src/main/java/org/example/poc/security/AccountsConfig.java
@Component("eventPermissions")
public class EventPermissions {

    public boolean canCreate(Authentication user) {
        return hasRole(user, "USER");
    }

    public boolean canModify(Authentication user) {
        return hasRole(user, "ADMIN");
    }

    private static boolean hasRole(Authentication user, String role) {
        return user != null && user.isAuthenticated() && user.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(("ROLE_" + role)::equals);
    }
}
