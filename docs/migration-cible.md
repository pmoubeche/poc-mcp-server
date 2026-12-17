# Migration des mocks vers la cible (PostgreSQL, Spring Session)

Ce document est écrit pour être suivi pas à pas, par une personne ou par un assistant de code (LLM).
Chaque étape renvoie à un **bloc principal** dans le code, repéré par `MOCK-CIBLE:<sujet>`, qui donne
le détail : ce qui est simulé, ce qui le remplace, les étapes, ce qu'il ne faut pas changer, comment vérifier.

## Trouver tous les repères

```powershell
git grep -n --untracked "MOCK-CIBLE"
```

| Forme du repère | Rôle |
|---|---|
| `/* MOCK-CIBLE:<sujet> — <titre>` … `*/` | **Bloc principal** : la consigne complète, au-dessus de la classe simulée |
| `// MOCK-CIBLE:<sujet> — … Bloc principal : <fichier>` | **Renvoi** : ce qu'il faut faire à cet endroit précis |
| `# MOCK-CIBLE…` (YAML, .env) / `<!-- MOCK-CIBLE… -->` (XML, HTML) | Configuration prête, en commentaire |

Champs d'un bloc principal, toujours dans cet ordre :

| Champ | Contenu |
|---|---|
| `AUJOURD'HUI` | Ce qui est simulé et ses limites |
| `CIBLE` | Ce qui le remplace, en étapes numérotées (fichiers, dépendances, SQL) |
| `DÉCISION HUMAINE` | Choix à faire valider avant de coder : ne pas trancher seul |
| `À VÉRIFIER AVANT DE CODER` | Nom ou schéma non vérifié : le lire dans le jar, la doc ou le dépôt, ne pas le deviner |
| `NE PAS CHANGER` | Comportements à garder tels quels (sécurité surtout) |
| `VÉRIFIER` | Tests à lancer, contrôle à la main |
| `PLAN` | Numéro de l'étape ci-dessous |
| `QUAND C'EST FAIT` | Repères à supprimer |

## Règles

1. Une étape à la fois, dans l'ordre ci-dessous ; une étape = un commit.
2. Après chaque étape : `cd backend` puis `./mvnw test` (Windows : `.\mvnw.cmd test`), et `npm run build` dans
   `frontend` si le front a changé. Tout doit passer avant l'étape suivante.
3. Supprimer les repères `MOCK-CIBLE` traités par l'étape (bloc principal et renvois) dans le même commit.
4. `DÉCISION HUMAINE` : s'arrêter et demander. `À VÉRIFIER AVANT DE CODER` : lire la source, ne rien inventer.
5. Ne jamais écrire de secret dans un fichier suivi par git : les secrets vont dans `backend/.env` (ignoré).

## Invariants de sécurité (à garder à chaque étape)

| Invariant | Où | Test qui le garde |
|---|---|---|
| Le LLM ne fait que **proposer** ; seul `POST /api/assistant/actions/{id}/confirm`, appelé par l'utilisateur, exécute | `EventProposalTool`, `PendingActionService` | `PendingActionServiceTest.proposingExecutesNothing` |
| Une action sert **une seule fois** (même avec deux clics simultanés, même avec plusieurs instances) | `PendingActionRepository.decide` | `twoSimultaneousConfirmationsExecuteOnce` |
| Une action appartient à **son utilisateur et sa conversation** | `PendingActionService` | `anotherUserCannotDecideIt`, `anotherConversationCannotConfirmIt` |
| Une conversation appartient à **son utilisateur** | `AssistantService.checkOwner` | `AssistantServiceTest.aConversationBelongsToItsUser` |
| Droits vérifiés **dans le service** (créer = USER, modifier/supprimer = ADMIN) | `EventService` (`@PreAuthorize`), `EventPermissions` | `theServiceItselfRefusesAModificationWithoutTheRight` |
| Le serveur MCP reste **en lecture seule** (`searchEvents` seul) | `EventMcpTools` | `McpServerTest` |
| Chat : connexion + jeton CSRF obligatoires | `WebSecurityConfig` | `OAuthFlowTest.theChatApiNeedsALoginAndTheCsrfToken` |

## Étapes

| # | Repère | Bloc principal | Migration Flyway | Décision humaine |
|---|---|---|---|---|
| 0 | — | (ci-dessous) | — | Base PostgreSQL disponible |
| 1 | `MOCK-CIBLE:spring-session` | `backend/src/main/java/org/example/poc/security/AccountsConfig.java` | `V1__spring_session.sql` | — |
| 2 | `MOCK-CIBLE:postgres` (actions) | `backend/src/main/java/org/example/poc/service/ia/InMemoryPendingActionRepository.java` | `V2__pending_action.sql` | Durée de conservation de la trace |
| 3 | `MOCK-CIBLE:spring-ai-session` | `backend/src/main/java/org/example/poc/config/SessionConfig.java` | `V3__spring_ai_session.sql` | — |
| 4 | `MOCK-CIBLE:comptes` | `backend/src/main/java/org/example/poc/security/AccountsConfig.java` | `V4__app_user.sql` (option A) | Option A (table) ou B (fournisseur d'identité) |
| 5 | `MOCK-CIBLE:postgres` (événements) | `backend/src/main/java/org/example/poc/service/InMemoryEventService.java` | selon le schéma d'event-finder | Source et schéma des événements |
| 6 | `MOCK-CIBLE:oauth` | `backend/src/main/java/org/example/poc/security/AuthorizationServerConfig.java` | `V6__oauth2.sql` (option B) | Option A (fournisseur d'identité) ou B (garder ce serveur) |
| 7 | — | (ci-dessous) | — | — |

### Étape 0 — Prérequis

- PostgreSQL 16 ou plus, une base `poc` et un utilisateur dédié.
- `backend/.env` : `DB_URL`, `DB_USER`, `DB_PASSWORD` (modèle commenté dans `backend/.env.example`).
- Tests : Docker démarré, pour un PostgreSQL Testcontainers.

### Étape 1 — Socle PostgreSQL et session HTTP (Spring Session JDBC)

1. `backend/pom.xml` : décommenter le bloc `MOCK-CIBLE` (JDBC, driver PostgreSQL, Flyway, Spring Session JDBC).
   Ne pas encore décommenter `spring-ai-starter-model-session-jdbc` (étape 3).
2. `backend/src/main/resources/application.yml` : décommenter `spring.datasource`, `spring.flyway`, `spring.session`.
3. Tests : ajouter en scope test `org.springframework.boot:spring-boot-testcontainers` et
   `org.testcontainers:testcontainers-postgresql` (versions gérées par Spring Boot), puis une
   `@TestConfiguration` qui déclare un `PostgreSQLContainer` annoté `@ServiceConnection`, importée par les
   tests `@SpringBootTest` (`AssistantServiceTest`, `SecuredServerTestSupport`).
4. Suivre ensuite le bloc `MOCK-CIBLE:spring-session` d'`AccountsConfig` (migration `V1__spring_session.sql`).

### Étape 7 — Fin

- `git grep -n --untracked "MOCK-CIBLE"` ne renvoie plus que ce document et le README.
- README : mettre à jour les sections « Simulé aujourd'hui → cible », « Configuration » et « Limites connues ».
- Retirer ce document, ou le garder comme trace de la migration.
