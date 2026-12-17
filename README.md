# POC assistant IA : Angular + Spring AI + llama.cpp

Fenêtre de chat (Angular 22) reliée à un back-end Spring Boot 4.2 / Spring AI 2.1, qui interroge
un llama-server (API compatible OpenAI). Le LLM appelle des outils branchés sur un service
d'événements simulé en mémoire. Le même back expose aussi un serveur MCP en lecture seule, protégé
par OAuth 2.1, pour des clients IA tiers (Mistral, ChatGPT, Claude…). Base : commit `019b334` d'event-finder.

```
Angular (chat widget)  →  /api/assistant/chat  →  AssistantService (ChatClient + mémoire + outils)  →  llama-server
                                                        ├→ EventSearchTool   (lecture)  ─┐
                                                        └→ EventProposalTool (écriture) ─┤→ EventService (InMemoryEventService)
                       →  /api/assistant/actions/{id}/confirm|cancel  →  PendingActionService ─┤
Client MCP tiers       →  POST /mcp + jeton  →  EventMcpTools (searchEvents) → EventSearchTool ──┘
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

1. Les outils `proposeEventCreation`, `proposeEventUpdate` et `proposeEventDeletion` valident les
   arguments, vérifient que l'événement existe, puis enregistrent une action en attente dans
   `PendingActionService`. Ils ne modifient rien et répondent au modèle que l'action attend l'utilisateur.
2. La réponse du chat contient `actions` : un identifiant et un libellé par action. Le front affiche
   une carte avec les boutons Confirmer et Annuler.
3. Seul `POST /api/assistant/actions/{id}/confirm` exécute l'action. Le navigateur n'envoie que
   l'identifiant et la conversation : le contenu de l'action est relu côté serveur et ne peut pas être
   modifié entre la proposition et la confirmation.
4. Une action est liée à sa conversation, à usage unique (un double clic reçoit 409), et expire
   après 15 minutes (`assistant.action-ttl`).
5. La décision est ajoutée à l'historique de la conversation : au tour suivant, le modèle sait ce qui
   a été fait ou annulé.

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

1. Secrets : copier `backend/.env.example` en `backend/.env` et renseigner `LLM_API_KEY` et
   `POC_OAUTH_PASSWORD` (le back refuse de démarrer sans ce dernier).
2. Back-end (port 8080) : `cd backend` puis `.\mvnw.cmd spring-boot:run`
3. Front-end (port 4200) : `cd frontend`, `npm install`, puis `npm start`
4. Ouvrir http://localhost:4200 et cliquer sur « Assistant IA ».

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
| `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` | `demo` / (vide, obligatoire) | Compte de connexion du serveur d'autorisation intégré |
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
- Retirés : la sécurité JWT de l'API du chat (POC local ; seul `/mcp` exige un jeton),
  `angular-tabler-icons` (incompatible avec Angular 22, remplacé par des SVG).

## Limites connues du POC

- Serveur d'autorisation de démonstration : un seul compte, pas d'écran de consentement (le client
  ne demande aucun scope), clés, clients et autorisations en mémoire. En production : le fournisseur
  d'identité de l'entreprise, des scopes par outil et des clés persistantes.
- `mcp-security` est un projet communautaire en 0.1.x, non officiel. Son point d'entrée 401 écrit
  `resource_metadata` sans guillemets : il est remplacé ici (`ResourceMetadataEntryPoint`).
- Résultats d'outils à traiter comme non fiables par les clients : les vraies données viendront de
  sites tiers (risque d'injection de prompt chez le client).
- API du chat sans authentification, donc réservée au réseau local : derrière ngrok ou un proxy,
  `/api/**` répond 403 (adresse du client lue dans `X-Forwarded-For`). Une conversation n'est liée à
  aucun utilisateur ; avec une vraie authentification, une action en attente doit aussi être liée à
  l'utilisateur qui l'a reçue.
- Actions en attente gardées en RAM : à mettre en base pour plusieurs instances du back.
- Le petit modèle écrit parfois « Confirmer » en Markdown ou formule la proposition de façon
  ambiguë ; la carte d'action, elle, reste la référence.
- Réponses non streamées : l'utilisateur attend la réponse complète (4 à 17 s mesurées avec un outil).
- Le Markdown renvoyé par le modèle s'affiche brut (`**gras**`).
- Petit modèle (4B) : il calcule mal les dates, d'où le calendrier des 7 prochains jours injecté dans
  les instructions. Les réponses restent à surveiller.
- Mémoire et événements en RAM, perdus au redémarrage.
