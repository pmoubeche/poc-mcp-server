# Consignes pour les assistants de code (LLM)

POC : chat Angular 22 → back Spring Boot 4.2 / Spring AI 2.1 → LLM (API compatible OpenAI), plus un serveur MCP
en lecture seule protégé par OAuth 2.1. Vue d'ensemble : `README.md`.

## Commandes

| Quoi | Commande |
|---|---|
| Tests du back (sans LLM ni réseau) | `cd backend` puis `./mvnw test` (Windows : `.\mvnw.cmd test`) |
| Build du front | `cd frontend` puis `npm run build` |
| Lancer | voir « Lancer » dans `README.md` |

## Règles à ne jamais enfreindre

- Le LLM ne fait que **proposer** les créations, modifications et suppressions ; seul l'utilisateur les exécute,
  en confirmant dans le chat. Ne jamais donner à un outil du LLM le pouvoir d'écrire directement.
- Le serveur MCP (`/mcp`) reste **en lecture seule**.
- Les droits sont vérifiés dans les services (`@PreAuthorize`, `EventPermissions`), pas seulement sur les URL.
- Secrets uniquement dans `backend/.env` (ignoré par git) : ne jamais les afficher ni les committer.

## Remplacer les mocks (PostgreSQL, Spring Session)

Tout ce qui est simulé porte le repère `MOCK-CIBLE:<sujet>`. Suivre **`docs/migration-cible.md`** :
ordre des étapes, invariants de sécurité et tests à garder, format des consignes dans le code.

```powershell
git grep -n --untracked "MOCK-CIBLE"
```
