# POC assistant IA : Angular + Spring AI + llama.cpp

Fenêtre de chat (Angular 22) reliée à un back-end Spring Boot 4.2 / Spring AI 2.1, qui interroge
un llama-server (API compatible OpenAI). Le LLM appelle des outils branchés sur un service
d'événements simulé en mémoire. Le même back expose aussi un serveur MCP en lecture seule, protégé
par OAuth 2.1, pour des clients IA tiers (Mistral, ChatGPT, Claude…). Base : commit `019b334` d'event-finder.

```
Angular (session + CSRF) →  /api/assistant/chat  →  AssistantService (ChatClient + mémoire + outils)  →  llama-server
                                                        ├→ EventSearchTool   (lecture, + lien SHOW_EVENTS) ─┐
                                                        └→ EventProposalTool (droits ? → EventCommand)  ────┤
                         →  /api/assistant/actions/{id}/confirm|cancel  →  PendingActionService             │
                                                        └→ EventActionExecutor ──→ EventService (@PreAuthorize) ┘
Client MCP tiers         →  POST /mcp + jeton  →  EventMcpTools (searchEvents) → EventSearchTool
                         →  /oauth2/* , /login  →  serveur d'autorisation intégré (jetons JWT)
```

## Architecture cible

![Architecture cible : le chat Angular et le ChatClient du back Spring, Mistral Studio relié par MCP au /mcp du back et à l'API Core BigData](docs/architecture-cible.svg)

Dans la cible, Mistral Studio remplace llama-server comme LLM du chat. Ses connecteurs MCP appellent
aussi le `/mcp` du back (OAuth, lecture seule) et le serveur MCP de l'API Core BigData : les échanges
entre Core BigData et le back passent par Mistral Studio, pas par un appel direct. Le POC tourne
aujourd'hui avec llama-server, et Core BigData n'y est pas branché.

## Le LLM propose, l'utilisateur décide

Le LLM lit directement (`searchEvents`), mais n'écrit jamais : créer, modifier ou supprimer un
événement passe par une confirmation dans la fenêtre de chat.

| Étape | Qui | Ce qui se passe |
|---|---|---|
| 1. Proposer | outil typé (`proposeEventCreation`, `…Update`, `…Deletion`) | Vérifie les **droits** de l'utilisateur connecté, valide, puis enregistre un `EventCommand` (données, pas de code) et un libellé construit par le serveur. Rien n'est modifié. Sans le droit : pas de proposition, le modèle explique le refus. |
| 2. Afficher | front | Carte Confirmer / Annuler (`actions` de la réponse). |
| 3. Décider | `POST /api/assistant/actions/{id}/confirm` | Le navigateur n'envoie que l'identifiant : la commande est relue côté serveur. Contrôles : même conversation, même utilisateur, non expirée (15 min), **usage unique** (comparer-et-écrire : un double clic reçoit 409). |
| 4. Exécuter | `EventActionExecutor` → `EventService` | Avec les droits de l'utilisateur : `@PreAuthorize` sur le service est le dernier rempart, quel que soit l'appelant. |
| 5. Tracer | `PendingActionRepository` | Statut (`EXECUTED`, `FAILED`, `CANCELLED`), date et résultat gardés 24 h ; la décision est ajoutée à l'historique de la conversation. |
| 6. Suite | front | Liens sans confirmation (`ClientAction`) : « Afficher ces N événements » filtre la liste, « Voir l'événement » la fait défiler jusqu'à lui. |

### Comptes et droits (simulés)

| Compte | Variables | Lire | Créer | Modifier / supprimer |
|---|---|---|---|---|
| `demo` | `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` | ✅ | ✅ | ❌ (refus expliqué par l'assistant) |
| `admin` | `POC_ADMIN_USER` / `POC_ADMIN_PASSWORD` | ✅ | ✅ | ✅ |

Règles dans `EventPermissions` (comme event-finder : créer = USER, modifier/supprimer = ADMIN).
La liste des événements reste lisible sans compte ; le chat exige d'être connecté (401 sinon).
Connexion par la page `/login` du back (session par cookie, jeton CSRF `XSRF-TOKEN` renvoyé par Angular).
Une conversation appartient à son utilisateur : un autre compte qui la réutilise reçoit 404.

### Simulé aujourd'hui → cible : repère `MOCK-CIBLE`

Chaque mock porte en commentaire le repère `MOCK-CIBLE:<sujet>`, dans un format fixe (`AUJOURD'HUI`, `CIBLE`,
`DÉCISION HUMAINE`, `NE PAS CHANGER`, `VÉRIFIER`…) pensé pour être repris par une personne ou un autre LLM.
Plan pas à pas, ordre des étapes et invariants de sécurité : [docs/migration-cible.md](docs/migration-cible.md).
Point d'entrée des assistants de code : [AGENTS.md](AGENTS.md). Une recherche globale trouve tous les repères :

```powershell
git grep -n --untracked "MOCK-CIBLE"
```

IntelliJ : Find in Files (Ctrl+Maj+F) sur `MOCK-CIBLE`, ou les ajouter à la vue TODO
(Settings › Editor › TODO › motif `\bMOCK-CIBLE\b.*`). Pour un seul sujet : `MOCK-CIBLE:postgres`, etc.

| Repère | Simulé aujourd'hui | Cible | Où |
|---|---|---|---|
| `MOCK-CIBLE:comptes` | 2 comptes en mémoire (`.env`) | Table des utilisateurs ou fournisseur d'identité (`oauth2Login`) | `AccountsConfig`, `EventPermissions`, `PocSecurityProperties`, `application.yml`, `.env.example`, front (`auth.store`, widget) |
| `MOCK-CIBLE:spring-session` | Session HTTP en mémoire (Tomcat) | Spring Session JDBC sur PostgreSQL, sans code à changer | `AccountsConfig`, `WebSecurityConfig`, `pom.xml`, `application.yml`, `auth.store` |
| `MOCK-CIBLE:postgres` | Actions en attente et événements en mémoire | Table `pending_action` (DDL et SQL fournis) ; événements d'event-finder | `InMemoryPendingActionRepository`, `PendingActionRepository`, `PendingActionService`, `InMemoryEventService`, `EventService`, `pom.xml`, `application.yml`, `.env.example` |
| `MOCK-CIBLE:spring-ai-session` | Conversations en mémoire | Dépôt JDBC des sessions Spring AI | `SessionConfig`, `AssistantService`, `pom.xml`, `application.yml`, `chat.store` |
| `MOCK-CIBLE:oauth` | Clients, autorisations et clés du serveur d'autorisation en mémoire | Fournisseur d'identité, ou classes `Jdbc*` de Spring Authorization Server | `AuthorizationServerConfig` |


## Serveur MCP (lecture seule)

`POST http://localhost:8080/mcp` (Streamable HTTP, sans session) expose un seul outil, `searchEvents`,
annoté `readOnlyHint` : les clients qui en tiennent compte ne demandent pas de confirmation pour l'appeler.

- Les outils d'écriture ne sont pas exposés : un client tiers les afficherait avec sa propre interface,
  sans nos boutons Confirmer et Annuler. Appelés par leur nom, ils renvoient une erreur « outil inconnu ».
- `EventMcpTools` (`@McpTool`) délègue à `EventSearchTool`, l'outil du chat : une seule logique de
  recherche. Ses descriptions sont écrites pour un modèle qui ne voit pas nos instructions système.
- Les en-têtes `Origin` et `Host` sont contrôlés (exigence de la spécification contre le DNS rebinding) :
  une page web d'une autre origine reçoit 403, un `Host` inconnu 421.

### OAuth 2.1 (spécification MCP « Authorization »)

`/mcp` n'accepte qu'un jeton JWT valide : signature, émetteur, expiration, et audience égale à l'URL de
`/mcp` (RFC 8707). Le back embarque le serveur d'autorisation, pour n'avoir qu'une URL à exposer :

1. Sans jeton, `/mcp` répond 401 avec
   `WWW-Authenticate: Bearer resource_metadata="…/.well-known/oauth-protected-resource/mcp"` (RFC 9728).
2. Ces métadonnées désignent le serveur d'autorisation, dont `/.well-known/oauth-authorization-server`
   (RFC 8414) donne les adresses suivantes.
3. Le client s'enregistre seul sur `/oauth2/register` (DCR, RFC 7591). Seules les redirections vers des
   origines connues sont acceptées (`POC_OAUTH_REDIRECT_ORIGINS` : localhost, Claude, ChatGPT, Mistral) ;
   un refus est journalisé avec l'URL en cause, à ajouter à la liste si le client est légitime.
4. L'utilisateur se connecte sur `/login` (compte `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` de `backend/.env`),
   puis le client échange le code contre un jeton (PKCE S256 obligatoire), valable 1 h.

Briques : Spring Security 7.2 (serveur d'autorisation et resource server) et `mcp-security` 0.1.15 de la
communauté Spring AI (DCR ouvert, audience issue du paramètre `resource`, contrôle d'audience).

Pour brancher le fournisseur d'identité de l'entreprise à la place du serveur intégré :
`POC_OAUTH_EMBEDDED=false` et `POC_OAUTH_ISSUER=https://…`. Il doit accepter l'enregistrement dynamique
et le paramètre `resource`, ce que tous ne font pas (Entra ID par exemple), ou bien on enregistre
chaque client à la main.

### HTTPS et URL publique

Mistral, ChatGPT et claude.ai appellent les serveurs MCP depuis leur cloud : il leur faut une URL
publique en HTTPS, avec un certificat reconnu. Le back reste en HTTP : le HTTPS est assuré devant lui
par ngrok en local, ou par le reverse proxy / l'ingress en production. Tomcat lit `X-Forwarded-Proto`
et `X-Forwarded-Host` (proxy local ou réseau privé uniquement) pour connaître l'URL publique.

1. `ngrok http 8080` donne une URL `https://….ngrok-free.app`.
2. Dans `backend/.env` : `POC_PUBLIC_URL=https://….ngrok-free.app` (émetteur des jetons, ressource `/mcp`,
   hôte accepté), puis redémarrer le back.
3. Déclarer le connecteur `https://….ngrok-free.app/mcp` dans le client (Mistral AI Studio ou Le Chat,
   ChatGPT, claude.ai) : il détecte OAuth, s'enregistre et ouvre la page de connexion.

Avec le plan gratuit de ngrok, la page de connexion passe d'abord par un avertissement de ngrok
(« Visit Site »). Les clés de signature, les clients enregistrés et les autorisations sont en mémoire :
après un redémarrage du back, il faut reconnecter le connecteur.

### Pour l'essayer en local

- Claude Code : `claude mcp add --transport http poc-evenements http://localhost:8080/mcp`, puis `/mcp`
  pour lancer la connexion OAuth dans le navigateur.
- MCP Inspector : `npx @modelcontextprotocol/inspector`, transport « Streamable HTTP », l'URL ci-dessus,
  puis les réglages d'authentification pour dérouler le parcours OAuth pas à pas.

## Lancer

1. Secrets : copier `backend/.env.example` en `backend/.env` et renseigner `LLM_API_KEY`,
   `POC_OAUTH_PASSWORD` et `POC_ADMIN_PASSWORD` (le back refuse de démarrer sans ces deux derniers).
2. Back-end (port 8080) : `cd backend` puis `.\mvnw.cmd spring-boot:run`
3. Front-end (port 4200) : `cd frontend`, `npm install`, puis `npm start`
4. Ouvrir http://localhost:4200, « Se connecter » (`demo` ou `admin`), puis « Assistant IA ».
   Le proxy d'`ng serve` relaie `/api`, `/login` et `/logout` vers le back : même origine, cookie de session partagé.

Tests du back-end, sans LLM ni réseau (modèle scripté) : `cd backend` puis `.\mvnw.cmd test`

## Configuration (variables d'environnement ou `backend/.env`)

| Variable | Défaut | Rôle |
|---|---|---|
| `LLM_API_KEY` | (vide) | Clé de llama-server (`--api-key`) |
| `LLM_BASE_URL` | `http://192.168.1.16:8091/v1` | URL de llama-server, terminée par `/v1` |
| `LLM_MODEL` | `local-model` | Nom du modèle (llama-server sert celui qu'il a chargé) |
| `LLM_MAX_CONCURRENT` | `2` | Appels simultanés au LLM, à aligner sur les slots (`-np`) |
| `LLM_TIMEOUT` | `PT2M` | Timeout d'un appel au LLM |
| `ASSISTANT_HISTORY_SIZE` | `10` | Messages d'historique renvoyés au modèle à chaque tour |
| `MCP_ALLOWED_ORIGINS` | `http://localhost:*,http://127.0.0.1:*` | Origines de navigateur acceptées sur `/mcp` |
| `MCP_ALLOWED_HOSTS` | `localhost:*,127.0.0.1:*` | En-têtes `Host` acceptés sur `/mcp`, en plus de l'hôte de `POC_PUBLIC_URL` |
| `POC_PUBLIC_URL` | `http://localhost:8080` | URL publique du back (`https://…` derrière ngrok ou un proxy) |
| `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` | `demo` / (vide, obligatoire) | Compte simulé `USER` : chat et serveur d'autorisation intégré |
| `POC_ADMIN_USER` / `POC_ADMIN_PASSWORD` | `admin` / (vide, obligatoire) | Compte simulé `USER` + `ADMIN` |
| `POC_OAUTH_REDIRECT_ORIGINS` | localhost, Claude, ChatGPT, Mistral | Redirections acceptées à l'enregistrement d'un client (`:*` tout port, `*.` tout sous-domaine) |
| `POC_OAUTH_ACCESS_TOKEN_TTL` | `PT1H` | Durée de vie des jetons d'accès |
| `POC_OAUTH_EMBEDDED` / `POC_OAUTH_ISSUER` | `true` / `POC_PUBLIC_URL` | Serveur d'autorisation intégré, ou émetteur externe |

Le llama-server actuel (Qwen3-VL-4B Q4_K_M) a 4 slots de 4096 tokens. Un tour avec recherche
consomme environ 2000 tokens de prompt (instructions, schémas des outils, résultat) : d'où un
historique limité à 10 messages. Le back journalise la durée et les tokens de chaque réponse.

## Ce qui change par rapport au commit event-finder

- `OllamaAssistantService` devient `AssistantService` (classe unique, plus de profils `mock`/`ollama`) ;
  le `ChatClient` est construit à partir du `ChatClient.Builder` (l'injection directe empêchait le démarrage).
- Starter OpenAI de Spring AI pointé sur llama-server, au lieu du starter Ollama.
- Mémoire de conversation (API Session de Spring AI 2.1) : `conversationId` généré par le back,
  fenêtre des 10 derniers messages, expiration après 2 h.
- Outil `searchEvents` (critères optionnels dont des mots du titre, au plus 10 résultats, aussi exposé en MCP) et outils
  de proposition (création, modification, suppression), branchés sur `EventService`, dont
  l'implémentation `InMemoryEventService` simule les données.
- Confirmation des actions refaite côté serveur (voir plus haut) : le commit faisait confiance au
  payload renvoyé par le navigateur.
- Validation des entrées, erreurs au format ProblemDetail, nombre d'appels simultanés au LLM borné,
  threads virtuels. Le front affiche les erreurs au lieu de les masquer.
- Droits repris d'event-finder (créer = USER, modifier/supprimer = ADMIN), mais vérifiés aussi sur
  le service (`@PreAuthorize`) : dans le commit, l'endpoint d'action appelait le service sans contrôle.
- Le commit faisait écrire au LLM `{type, label, payload}` : ici des outils typés, un libellé construit
  par le serveur à partir de la commande, et des liens de navigation (`ClientAction`).
- Retirés : la sécurité JWT de l'API du chat (remplacée par une session par cookie + CSRF ; seul
  `/mcp` exige un jeton), `angular-tabler-icons` (incompatible avec Angular 22, remplacé par des SVG).

## Limites connues du POC

- Serveur d'autorisation de démonstration : comptes simulés, pas d'écran de consentement (le client
  ne demande aucun scope), clés, clients et autorisations en mémoire. En production : le fournisseur
  d'identité de l'entreprise, des scopes par outil et des clés persistantes.
- `mcp-security` est un projet communautaire en 0.1.x, non officiel. Son point d'entrée 401 écrit
  `resource_metadata` sans guillemets : il est remplacé ici (`ResourceMetadataEntryPoint`).
- Résultats d'outils à traiter comme non fiables par les clients : les vraies données viendront de
  sites tiers (risque d'injection de prompt chez le client).
- API du chat réservée au réseau local : derrière ngrok ou un proxy, `/api/**` répond 403 (adresse du
  client lue dans `X-Forwarded-For`), même connecté.
- Sessions, conversations et actions en attente en RAM : un seul back, tout est perdu au redémarrage
  (voir « Simulé aujourd'hui → cible » pour PostgreSQL et Spring Session).
- Le petit modèle écrit parfois « Confirmer » en Markdown ou formule la proposition de façon
  ambiguë ; la carte d'action, elle, reste la référence.
- Réponses non streamées : l'utilisateur attend la réponse complète (4 à 17 s mesurées avec un outil).
- Le Markdown renvoyé par le modèle s'affiche brut (`**gras**`).
- Petit modèle (4B) : il calcule mal les dates, d'où le calendrier des 7 prochains jours injecté dans
  les instructions. Les réponses restent à surveiller.
- Mémoire et événements en RAM, perdus au redémarrage.
