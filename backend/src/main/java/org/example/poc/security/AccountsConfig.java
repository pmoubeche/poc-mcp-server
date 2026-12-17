package org.example.poc.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.util.StringUtils;

/*
 * MOCK-CIBLE:spring-session — Session HTTP de connexion gardée en mémoire
 *
 * AUJOURD'HUI    : après POST /login, Spring Security range le contexte de sécurité dans la HttpSession ;
 *                  Tomcat la garde en mémoire (cookie JSESSIONID). Perdue au redémarrage, propre à une instance.
 * CIBLE          : Spring Session JDBC sur PostgreSQL. AUCUN CODE JAVA À ÉCRIRE : seulement de la configuration.
 *   1. backend/pom.xml : décommenter le bloc « MOCK-CIBLE » (spring-boot-starter-session-jdbc,
 *      spring-boot-starter-jdbc, org.postgresql:postgresql, Flyway).
 *   2. Créer backend/src/main/resources/db/migration/V1__spring_session.sql : copier tel quel le fichier
 *      org/springframework/session/jdbc/schema-postgresql.sql du jar org.springframework.session:spring-session-jdbc
 *      (tables SPRING_SESSION et SPRING_SESSION_ATTRIBUTES).
 *   3. backend/src/main/resources/application.yml : décommenter spring.datasource, spring.flyway et spring.session
 *      (spring.session.jdbc.initialize-schema: never, car c'est Flyway qui crée les tables).
 *   4. Recommandé : déclarer un bean PostgreSqlJdbcIndexedSessionRepositoryCustomizer (classe fournie par
 *      spring-session-jdbc) : écriture des attributs en « upsert », sans erreur de clé dupliquée quand deux
 *      requêtes du même navigateur arrivent en même temps.
 *   Effets attendus : la session survit au redémarrage et est partagée entre instances ; le cookie s'appelle
 *   SESSION au lieu de JSESSIONID (le front ne le lit jamais : rien à changer dans Angular).
 * NE PAS CHANGER : - le jeton CSRF reste dans le cookie XSRF-TOKEN (csrf.spa() dans WebSecurityConfig) ;
 *                  - POST /logout répond 204 (le front l'attend) ;
 *                  - ce qui est rangé en session doit être Serializable (le User de Spring Security l'est).
 * VÉRIFIER       : ./mvnw test, en particulier OAuthFlowTest.theChatApiNeedsALoginAndTheCsrfToken
 *                  (connexion, /api/me, CSRF, déconnexion). À la main : se connecter, redémarrer le back,
 *                  recharger la page : toujours connecté.
 * PLAN           : docs/migration-cible.md, étape 1.
 * QUAND C'EST FAIT : supprimer ce bloc et les renvois « MOCK-CIBLE:spring-session ».
 */
/*
 * MOCK-CIBLE:comptes — Comptes utilisateurs simulés en mémoire
 *
 * AUJOURD'HUI    : le bean accounts() ci-dessous crée un InMemoryUserDetailsManager avec 2 comptes :
 *                    - « demo »  : rôle USER          (chercher, faire créer un événement) ;
 *                    - « admin » : rôles USER et ADMIN (aussi faire modifier et supprimer).
 *                  Noms et mots de passe : propriétés poc.accounts.* (record PocSecurityProperties.Accounts),
 *                  alimentées par backend/.env (POC_OAUTH_USER / POC_OAUTH_PASSWORD, POC_ADMIN_USER / POC_ADMIN_PASSWORD).
 * CIBLE          : DÉCISION HUMAINE entre l'option A et l'option B, à demander avant de coder.
 *   Option A — comptes dans PostgreSQL :
 *     1. Créer backend/src/main/resources/db/migration/V4__app_user.sql (si la base d'event-finder a déjà une table
 *        des utilisateurs, la réutiliser au lieu de créer celles-ci) :
 *          CREATE TABLE app_user (
 *              username      varchar(100) PRIMARY KEY,
 *              password_hash varchar(100) NOT NULL,           -- haché, format {bcrypt}…, jamais en clair
 *              enabled       boolean      NOT NULL DEFAULT true
 *          );
 *          CREATE TABLE app_user_role (
 *              username varchar(100) NOT NULL REFERENCES app_user ON DELETE CASCADE,
 *              role     varchar(20)  NOT NULL CHECK (role IN ('USER', 'ADMIN')),
 *              PRIMARY KEY (username, role)
 *          );
 *     2. Remplacer le bean accounts() par un org.springframework.security.provisioning.JdbcUserDetailsManager :
 *          setUsersByUsernameQuery("SELECT username, password_hash, enabled FROM app_user WHERE username = ?")
 *          setAuthoritiesByUsernameQuery("SELECT username, 'ROLE_' || role FROM app_user_role WHERE username = ?")
 *     3. Mots de passe vérifiés par PasswordEncoderFactories.createDelegatingPasswordEncoder() (déjà utilisé ici).
 *     4. Tests : créer les comptes de test (rôle USER, et rôles USER + ADMIN) dans la base de test.
 *   Option B — fournisseur d'identité de l'entreprise (OIDC) :
 *     1. backend/pom.xml : spring-boot-starter-security-oauth2-client ; application.yml :
 *        spring.security.oauth2.client.registration.<id>.* (client-id ; secret dans backend/.env).
 *     2. WebSecurityConfig : remplacer .formLogin(...) par .oauth2Login(...), convertir les rôles du fournisseur
 *        en ROLE_USER / ROLE_ADMIN (GrantedAuthoritiesMapper), puis supprimer le bean accounts().
 *     3. Front : AuthStore.login() (frontend/src/app/shared/store/auth.store.ts) pointe sur
 *        /oauth2/authorization/<id> ; frontend/proxy.conf.json relaie aussi /oauth2 et /login/oauth2 vers le back.
 *   Dans les deux cas, supprimer ensuite : le record PocSecurityProperties.Accounts et le composant accounts de
 *   PocSecurityProperties, le bloc poc.accounts d'application.yml, les variables POC_*_USER / POC_*_PASSWORD de
 *   backend/.env.example, les propriétés poc.accounts.* des tests (SecuredServerTestSupport, AssistantServiceTest).
 * NE PAS CHANGER : - les noms de rôles USER et ADMIN : EventPermissions s'appuie dessus ;
 *                  - Authentication.getName() doit rester un identifiant unique et stable : il est enregistré comme
 *                    propriétaire des actions (pending_action.owner) et des conversations (métadonnée owner).
 * VÉRIFIER       : ./mvnw test — OAuthFlowTest se connecte par /login (option A) ; AssistantServiceTest et
 *                  PendingActionServiceTest vérifient les droits USER / ADMIN.
 * PLAN           : docs/migration-cible.md, étape 4.
 * QUAND C'EST FAIT : supprimer ce bloc et les renvois « MOCK-CIBLE:comptes ».
 */
/**
 * Comptes de connexion du chat et du serveur d'autorisation MCP (page /login commune).
 * Simulés en mémoire : voir les blocs MOCK-CIBLE ci-dessus pour leur remplacement.
 */
@Configuration(proxyBeanMethods = false)
class AccountsConfig {

    @Bean
    UserDetailsService accounts(PocSecurityProperties properties) {
        var accounts = properties.accounts();
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        return new InMemoryUserDetailsManager(
                account(accounts.userName(), accounts.userPassword(), "POC_OAUTH_PASSWORD", encoder, "USER"),
                account(accounts.adminName(), accounts.adminPassword(), "POC_ADMIN_PASSWORD", encoder, "USER", "ADMIN"));
    }

    private static UserDetails account(String name, String password, String variable, PasswordEncoder encoder,
                                       String... roles) {
        if (!StringUtils.hasText(password)) {
            throw new IllegalStateException(variable + " est vide : renseignez-le dans backend/.env "
                    + "(mot de passe du compte « " + name + " »).");
        }
        return User.withUsername(name).password(encoder.encode(password)).roles(roles).build();
    }
}
