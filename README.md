# POC assistant IA : Angular + Spring AI + MCP

Fenêtre de chat Angular 22 reliée à un back Spring Boot 4.2 / Spring AI 2.1, qui interroge un LLM compatible
OpenAI (llama-server aujourd'hui, Mistral Studio dans la cible). Le LLM lit et propose ; seul l'utilisateur
confirme les écritures. Le back expose aussi un serveur MCP en lecture seule, protégé par OAuth 2.1, et garde
tout dans PostgreSQL. Lancer, configurer, exposer en HTTPS : [docs/exploitation.md](docs/exploitation.md).

| Brique | Rôle | Code |
|---|---|---|
| Chat | `ChatClient`, mémoire de conversation, outils | `AssistantService` |
| Outils du chat | `@Tool` qui lisent et proposent ; `ToolContext` pour l'utilisateur et les liens | `EventSearchTool`, `EventProposalTool`, `ChatTurn` |
| Confirmation | Seul l'utilisateur exécute, une seule fois | `PendingActionService`, table `pending_action` |
| Serveur MCP | `searchEvents` en lecture seule, pour les IA externes | `EventMcpTools` |
| OAuth 2.1 | Serveur d'autorisation intégré, tout en base | `AuthorizationServerConfig`, tables `oauth2_*` |
| PostgreSQL | Sessions, conversations, actions, comptes, événements, OAuth | Liquibase |

## Architecture cible

![Architecture cible : écrans et chat Angular, EventController et ChatClient du back qui partagent EventService, client REST de l'API Core BigData ; tâche de nuit et serveur MCP chez Core BigData ; Mistral Studio comme LLM ; IA externes par les serveurs MCP](docs/architecture-cible.svg)

- Le chat passe toujours par le back : lui seul connaît l'utilisateur, affiche la carte Confirmer et appelle
  Core BigData.
- Écrans et chat partagent `EventService`. Dans le POC, il lit la table `event` ; dans la cible, il appelle
  l'API REST de Core BigData.
- Les serveurs MCP, le nôtre et celui de Core BigData, ne servent qu'aux IA externes.

## Le LLM propose, l'utilisateur décide

| Étape | Qui | Ce qui se passe |
|---|---|---|
| 1. Proposer | Outils `propose*` | Vérifient les droits, enregistrent une commande typée (`EventCommand`) et un libellé construit par le serveur. Rien n'est modifié. |
| 2. Confirmer | L'utilisateur, carte du chat | `POST /api/assistant/actions/{id}/confirm` : même utilisateur, même conversation, non expirée (15 min), usage unique (un double clic reçoit 409). |
| 3. Exécuter | `EventService` | Avec les droits de l'utilisateur : `@PreAuthorize` sur le service, quel que soit l'appelant. |
| 4. Tracer | Table `pending_action` | Statut, date et résultat gardés 24 h. |

| Compte | Lire | Créer | Modifier, supprimer |
|---|---|---|---|
| `demo` | ✅ | ✅ | ❌ refus expliqué par l'assistant |
| `admin` | ✅ | ✅ | ✅ |

Connexion par `/login` (cookie de session et jeton CSRF). Une conversation n'appartient qu'à son utilisateur.

## Choisir : @Tool, ToolContext ou serveur MCP

Un `@Tool` sert notre chat ; le `ToolContext` lui passe ce que le back sait et que le LLM ne doit ni voir ni
inventer ; un serveur MCP sert les IA des autres, chez celui qui a les données.

| | `@Tool` + `ToolContext` | Serveur MCP |
|---|---|---|
| Appelé par | Notre `ChatClient` | Un client IA externe : Le Chat, ChatGPT, Claude, agents Mistral |
| Connaît l'utilisateur | Par le `ToolContext` (`ChatTurn`), jamais envoyé au LLM | Par le jeton OAuth |
| Agit sur l'IHM (liens, carte Confirmer) | Oui | Non : le client n'a pas nos écrans |
| Écriture | Proposer seulement | Jamais |

![Arbre de décision : une IA externe passe par un serveur MCP chez qui a les données ; notre chat passe par un @Tool, vers l'API REST pour quelques lignes, vers un agrégat pour un calcul sur tout, par une proposition à confirmer pour une écriture, et relit une synthèse préparée la nuit](docs/synthese-decision.svg)

| Cas d'usage | Quand | Côté Java/Angular | Côté Core BigData |
|---|---|---|---|
| Chercher ou résumer quelques événements | À la demande | `@Tool`, liens vers les fiches | REST : liste bornée |
| Graphique par ville ou par semaine | À la demande | `@Tool` ; Angular dessine avec les chiffres de l'outil, jamais retapés par le LLM | REST : agrégat |
| Tags les plus fréquents sur 100 000 événements | À la demande | `@Tool` | REST : comptage (`GROUP BY`) |
| Résumé rédigé de tous les événements | La nuit, relu à la demande | `@Tool` qui relit le résumé | Tâche de nuit, résumé servi par REST |
| Créer, modifier, supprimer | Après Confirmer | `propose*` + carte à confirmer | REST en écriture |
| Ouvrir une fiche, filtrer la liste | À la demande | Liens `ClientAction` | — |
| Une IA externe lit les événements | À la demande | — | Serveur MCP, mêmes calculs que REST |
| Une IA externe lit des données propres à l'appli | À la demande | `/mcp` du back | — |

Règles : pas d'écriture sans la carte Confirmer, et aucune par MCP ; pas de `ToolContext` en MCP (l'utilisateur
y est connu par le jeton) ; une seule logique derrière REST, `@Tool` et MCP (`EventMcpTools` appelle
`EventSearchTool`, comme le chat) ; le LLM ne compte jamais.

## Gros volumes et tâches de nuit

![Volume en tokens : 100 000 événements font environ 8 millions de tokens, 50 000 environ 4 millions, pour une fenêtre de contexte d'environ 128 000 tokens ; le top 20 des tags fait environ 500 tokens](docs/core-bigdata-volume.svg)

100 000 événements ne tiennent dans aucun LLM : Core BigData calcule (comptages, totaux, échantillon) et le
LLM ne reçoit que le résultat. Passer par un serveur MCP n'y change rien : même requête, même calcul, même
volume ; le back, lui, ne fait qu'un appel HTTP de quelques Ko.

![À la demande : question, @Tool avec ToolContext, requête ou agrégat chez Core BigData, réponse en quelques secondes. La nuit : planificateur, tâche de nuit par lots, LLM qui résume 100 lots, résumé stocké chez Core BigData et relu le jour par le chat](docs/synthese-demande-ou-nuit.svg)

Ce qui tient en quelques secondes se fait à la demande. Un résumé rédigé de tout se prépare la nuit, par lots
qui tiennent chacun dans le contexte du LLM, et le chat le relit le jour. Les ordres de grandeur (≈ 80 tokens
par événement, ≈ 128 k tokens de contexte) ne sont pas des mesures.

## Serveur MCP : authentification et autorisations

`POST /mcp` (Streamable HTTP, sans session) expose un seul outil, `searchEvents`, annoté `readOnlyHint`. Les
outils d'écriture n'y sont pas : un client tiers n'a pas notre carte Confirmer.

![Parcours OAuth 2.1 du serveur MCP : 401 et découverte, enregistrement dans oauth2_registered_client, connexion sur /login avec app_user, code puis jeton avec PKCE stocké dans oauth2_authorization, appel de /mcp avec le jeton JWT](docs/mcp-oauth.svg)

| Étape | Détail |
|---|---|
| 1. Sans jeton | 401 avec `WWW-Authenticate: Bearer resource_metadata="…"` (RFC 9728) |
| 2. Découverte | `/.well-known/oauth-protected-resource/mcp`, puis `/.well-known/oauth-authorization-server` (RFC 8414) |
| 3. Enregistrement | `/oauth2/register` (DCR, RFC 7591) ; redirections acceptées seulement vers des origines connues (`POC_OAUTH_REDIRECT_ORIGINS` : localhost, Claude, ChatGPT, Mistral), refus journalisés |
| 4. Connexion | `/login` avec le compte `demo` ou `admin` |
| 5. Jeton | Code + PKCE S256 → JWT valable 1 h, audience égale à l'URL de `/mcp` (RFC 8707) |
| 6. Appel | Signature, émetteur, expiration et audience vérifiés à chaque appel |

| Table PostgreSQL | Contenu |
|---|---|
| `oauth2_registered_client` | Clients MCP enregistrés |
| `oauth2_authorization` | Codes et jetons ; purgée chaque heure, un jour après expiration |
| `oauth2_authorization_consent` | Consentements aux scopes (aucun n'est demandé dans le POC) |
| `oauth2_signing_key` | Clé RSA de signature des jetons, partie privée chiffrée (`POC_OAUTH_KEY_PASSWORD`) |
| `app_user` | Comptes `demo` et `admin`, mots de passe hachés (bcrypt) |

Tout étant en base, un client MCP connecté le reste après un redémarrage du back. En plus : `Origin` et `Host`
contrôlés sur `/mcp` contre le DNS rebinding (403 ou 421), et API du chat réservée au réseau local.

Briques : Spring Security 7.2 (serveur d'autorisation et resource server) et `mcp-security` 0.1.15 de la
communauté Spring AI. Pour le fournisseur d'identité de l'entreprise : `POC_OAUTH_EMBEDDED=false` et
`POC_OAUTH_ISSUER=https://…` ; il doit accepter l'enregistrement dynamique et le paramètre `resource` (ce
n'est pas le cas d'Entra ID, par exemple), sinon chaque client est enregistré à la main.

## Base de données

```
base poc (PostgreSQL 17, port 5433)
 ├─ spring_session*       session de connexion (cookie SESSION)
 ├─ pending_action        actions proposées par le LLM + trace
 ├─ ai_session*           conversations du chat (Spring AI)
 ├─ app_user              comptes demo et admin
 ├─ event                 événements (11 de démonstration au départ)
 └─ oauth2_*              clients MCP, jetons, clé de signature
```

Schéma géré par Liquibase (changesets SQL jamais modifiés une fois appliqués). Tests sur un PostgreSQL jetable
(Testcontainers, Docker requis). Créer la base, recaler les événements de démonstration, changer un mot de
passe : [docs/exploitation.md](docs/exploitation.md#base-de-données).

## Limites du POC

- Serveur d'autorisation de démonstration : deux comptes, pas de scopes, une clé de signature sans rotation.
  En production : le fournisseur d'identité de l'entreprise et des scopes par outil.
- `mcp-security` est un projet communautaire en 0.1.x ; son point d'entrée 401 est remplacé
  (`ResourceMetadataEntryPoint`).
- Les clients doivent traiter les résultats d'outils comme non fiables (injection de prompt par des données
  tierces).
- Petit modèle local (4B) : dates mal calculées (calendrier injecté dans les instructions), réponses non
  streamées (4 à 17 s), Markdown affiché brut.
- Core BigData n'est pas branché : `EventService` lit la table `event`.
