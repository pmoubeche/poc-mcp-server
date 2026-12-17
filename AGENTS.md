# Consignes pour les assistants de code (LLM)

POC : chat Angular 22 → back Spring Boot 4.2 / Spring AI 2.1 → LLM (API compatible OpenAI), plus un serveur MCP
en lecture seule protégé par OAuth 2.1. Vue d'ensemble : `README.md`.

## Commandes

| Quoi | Commande |
|---|---|
| Tests du back (sans LLM ni réseau ; Docker requis) | `cd backend` puis `./mvnw test` (Windows : `.\mvnw.cmd test`) |
| Build du front | `cd frontend` puis `npm run build` |
| Lancer, configurer | `docs/exploitation.md` |

## Règles à ne jamais enfreindre

- Le LLM ne fait que **proposer** les créations, modifications et suppressions ; seul l'utilisateur les exécute,
  en confirmant dans le chat. Ne jamais donner à un outil du LLM le pouvoir d'écrire directement.
- Le serveur MCP (`/mcp`) reste **en lecture seule**.
- Les droits sont vérifiés dans les services (`@PreAuthorize`, `EventPermissions`), pas seulement sur les URL.
- Secrets uniquement dans `backend/.env` (ignoré par git) : ne jamais les afficher ni les committer.

## Base de données

PostgreSQL, base `poc` (README, « Base de données »). Le schéma n'est modifié que par Liquibase :

- ajouter un changeset SQL dans `backend/src/main/resources/db/changelog` (`ddl/` pour le schéma, `dml/` pour les
  données) et l'inclure dans `db.changelog-master.yaml` ; ne jamais modifier un changeset déjà appliqué ;
- tests sur un PostgreSQL jetable (Testcontainers, Docker requis) : importer `PostgresTestConfig` ; `@JdbcTest`
  pour tester un dépôt seul.

## Invariants de sécurité et tests qui les gardent

| Invariant | Où | Test |
|---|---|---|
| Le LLM ne fait que **proposer** ; seul `POST /api/assistant/actions/{id}/confirm`, appelé par l'utilisateur, exécute | `EventProposalTool`, `PendingActionService` | `PendingActionServiceTest.proposingExecutesNothing` |
| Une action sert **une seule fois**, même avec deux clics simultanés et plusieurs instances : un seul `UPDATE` conditionnel | `JdbcPendingActionRepository.decide` | `JdbcPendingActionRepositoryTest.twoSimultaneousDecisionsHaveOneWinner`, `PendingActionServiceTest.twoSimultaneousConfirmationsExecuteOnce` |
| Une action appartient à **son utilisateur et sa conversation** | `PendingActionService` | `anotherUserCannotDecideIt`, `anotherConversationCannotConfirmIt` |
| Une conversation appartient à **son utilisateur** (métadonnée `owner`) | `AssistantService.checkOwner` | `AssistantServiceTest.aConversationBelongsToItsUser` |
| Droits vérifiés **dans le service** (créer = USER, modifier/supprimer = ADMIN) | `EventService` (`@PreAuthorize`), `EventPermissions` | `theServiceItselfRefusesAModificationWithoutTheRight` |
| Le serveur MCP reste **en lecture seule** (`searchEvents` seul) | `EventMcpTools` | `McpServerTest` |
| Chat : connexion + jeton CSRF obligatoires | `WebSecurityConfig` | `OAuthFlowTest.theChatApiNeedsALoginAndTheCsrfToken` |
| Mots de passe hachés, clé de signature OAuth chiffrée en base | `JdbcAccounts`, `SigningKeyStore` | `JdbcAccountsTest`, `SigningKeyStoreTest` |
