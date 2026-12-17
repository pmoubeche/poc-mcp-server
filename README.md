# POC assistant IA : Angular + Spring AI + llama.cpp

Fenêtre de chat (Angular 22) reliée à un back-end Spring Boot 4.2 / Spring AI 2.1, qui interroge
un llama-server (API compatible OpenAI). Le LLM appelle des outils branchés sur un service
d'événements, dans PostgreSQL. Le même back expose aussi un serveur MCP en lecture seule, protégé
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

### Cas concret : les événements viennent de l'API Core BigData

Hypothèse : Core BigData expose les événements par une API REST, et l'appli les affiche en passant par le
back. Dans le chat, on veut par exemple « résume les prochains événements » ou « fais un graphique par
ville ». D'autres demandes ne concernent que l'appli Java/Angular : ouvrir une fiche, filtrer la liste…

Recommandation : un seul chemin. Le back est le seul à appeler Core BigData, pour les écrans comme pour le
chat, et le chat n'a pas besoin de serveur MCP.

![Cas Core BigData : les écrans et le chat du front Angular passent par le même EventService du back, client REST de l'API Core BigData ; le serveur MCP de Core BigData ne sert qu'aux IA externes](docs/core-bigdata-architecture.svg)

Les écrans et le chat utilisent le même `EventService`. Dans le POC, seule son implémentation changerait :
`JdbcEventService` serait remplacé par un client REST de Core BigData (`RestClient`). `EventController`,
`EventSearchTool` et les outils `propose*` resteraient tels quels.

Contrairement au schéma « Architecture cible » ci-dessus, le chat n'appelle pas Core BigData par les
connecteurs MCP de Mistral Studio : par ce chemin, le back ne verrait ni l'appel ni l'utilisateur, et une
écriture échapperait à la carte Confirmer / Annuler. Ces connecteurs restent utiles aux agents de Mistral
Studio.

| Demande dans le chat | Outil du back | Appel à Core BigData | Ce qui s'affiche |
|---|---|---|---|
| « Résume les prochains événements » | `upcomingEvents(du, au, max 20)` | `GET /events?from=&to=` | Texte du LLM, avec des liens vers les fiches |
| « Fais un graphique par ville ou par semaine » | `countEvents(groupBy, du, au)` | `GET /events/stats`, calculé chez Core BigData | Graphique dessiné par Angular |
| « Crée », « modifie », « supprime » | `propose*` (existent déjà) | Écriture, seulement après Confirmer | Carte à confirmer |
| « Ouvre la fiche », « filtre la liste » (Java/Angular seul) | Liens `ClientAction` (existent déjà) | Aucun | Navigation dans l'appli |
| Données propres à l'appli (favoris, préférences…) | Outil Java local | Aucun : base `poc` | Texte |

`upcomingEvents`, `countEvents` et les deux URL de Core BigData sont des exemples : ces outils n'existent
pas encore dans le POC.

Pour un graphique, le LLM choisit l'outil et ses paramètres, puis écrit le commentaire ; il ne fournit
jamais les chiffres, qu'il pourrait mal recopier. L'outil renvoie les données, le back les joint à la
réponse (comme les liens `ClientAction` aujourd'hui) et Angular dessine le graphique avec ces données.

![Cas Core BigData : séquence d'un graphique demandé dans le chat, les chiffres allant de Core BigData au graphique sans être retapés par le LLM](docs/core-bigdata-graphique.svg)

| Serveur MCP | Utile ? |
|---|---|
| Pour notre chat | Non : le back appelle ses outils Java directement. |
| Sur Core BigData | Oui, si d'autres IA (Le Chat, ChatGPT, agents d'autres équipes) doivent lire ces données. C'est à l'équipe Core BigData de le publier, une fois pour tout le monde. |
| Notre `/mcp` | Seulement pour ce que notre appli ajoute en propre. Un `searchEvents` qui ne ferait que relayer Core BigData ferait doublon. |

Même si Core BigData publie un serveur MCP, le back garde son client REST : un seul client pour les écrans
et le chat, des descriptions d'outils écrites pour notre chat, et des tests sans LLM.

Points d'attention :

- Volume : les outils renvoient des résultats bornés (20 événements, ou des totaux déjà calculés), jamais
  des milliers de lignes. Les calculs lourds restent chez Core BigData.
- Identité : le back appelle Core BigData avec le jeton de l'utilisateur, relayé ou échangé (RFC 8693). Les
  droits sont donc les mêmes dans le chat et dans les écrans.

### Gros volumes : analyser 50 000 à 100 000 événements

Question : pour résumer 100 000 événements, ou trouver les tags les plus fréquents, vaut-il mieux laisser
Mistral Studio passer par un serveur MCP, pour ne pas charger le back Java ? Non : ce qui bloque, c'est le
volume. Aucun LLM ne peut lire 100 000 événements, qu'il soit appelé par le back ou par un agent Mistral.
Core BigData fait donc les calculs, et le LLM ne reçoit que le résultat.

![Volume en tokens : 100 000 événements font environ 8 millions de tokens, 50 000 environ 4 millions, pour une fenêtre de contexte d'environ 128 000 tokens ; le top 20 des tags fait environ 500 tokens](docs/core-bigdata-volume.svg)

Les événements bruts dépassent de très loin la fenêtre de contexte, alors qu'un résultat déjà calculé y
tient sans problème.

![Outil Java ou connecteur MCP : dans les deux cas, un appel HTTP à Core BigData, qui compte les tags sur 100 000 lignes et renvoie 20 lignes](docs/core-bigdata-outil-ou-mcp.svg)

Avec ou sans MCP, le travail est le même : la seule différence est qui transmet la requête à Core BigData.
Le travail lourd se fait chez Core BigData, et le back Java ne fait qu'un appel HTTP qui renvoie environ 2 Ko.

| Demande | Calculé par | Ce que reçoit le LLM |
|---|---|---|
| Tags les plus fréquents | Core BigData : comptage SQL (`GROUP BY`) | Top 20 des tags avec leurs nombres, ≈ 500 tokens |
| Répartition par mois, ville ou catégorie | Core BigData : totaux | Quelques dizaines de lignes |
| « Résume ce qui se passe ce trimestre » | Core BigData : totaux + un échantillon d'environ 200 événements | ≈ 20 k tokens, réponse en quelques secondes |
| Résumé rédigé de tous les événements | Tâche de fond par lots, résultat stocké (schéma ci-dessous) | Le résumé final |

Il ne faut jamais demander au LLM de compter : il se trompe, alors que la base ne se trompe pas. Le LLM sert
à choisir la bonne question, à regrouper les tags proches (« jazz », « Jazz manouche »…) dans le top 200,
et à rédiger.

![Résumé de 100 000 événements : une tâche de nuit découpe les lignes de Core BigData en 100 lots résumés par le LLM, stocke le résumé final, que le chat lit en une seconde](docs/core-bigdata-resume-par-lots.svg)

| Charge du back Java | |
|---|---|
| Recommandé : il transmet la demande « top 20 des tags » | 1 appel HTTP, ≈ 2 Ko : négligeable |
| À éviter : il télécharge les 100 000 événements | ≈ 100 Mo de données en mémoire et plusieurs secondes, alors que le LLM ne pourrait de toute façon pas les lire |

| Le serveur MCP est-il utile ? | |
|---|---|
| Pour le volume, la performance | Non : même requête, même calcul chez Core BigData, même résultat |
| Si d'autres IA ou des agents Mistral Studio doivent faire ces analyses | Oui : un serveur MCP chez Core BigData, qui propose les mêmes calculs que son API REST |
| Pour notre chat | Non, il passe toujours par le back : identité de l'utilisateur, carte Confirmer, tests sans LLM |

La taille de contexte (≈ 128 k tokens) et les 80 tokens par événement sont des ordres de grandeur, pas des
mesures. La conclusion reste la même avec un modèle deux fois plus grand.

## Synthèse : tool, ToolContext ou serveur MCP ?

Résumé des sections précédentes, pour décider où placer chaque fonction IA, côté Java/Angular et côté API
Core BigData, à la demande comme la nuit.

En une phrase : un `@Tool` sert notre chat ; le `ToolContext` lui passe ce que le back sait et que le LLM
ne doit ni voir ni inventer ; un serveur MCP sert les IA des autres, chez celui qui a les données.

| | `@Tool` (Spring AI) | `ToolContext` | Serveur MCP |
|---|---|---|---|
| Ce que c'est | Méthode Java que le LLM de notre chat peut appeler | Données passées par le back à l'outil, jamais envoyées au LLM | Outils publiés sur le réseau, selon le protocole MCP |
| Appelé par | Notre `ChatClient` | Accompagne chaque appel d'un `@Tool` | Un client IA externe : Le Chat, ChatGPT, Claude, agents Mistral |
| Sait qui est l'utilisateur | Par le `ToolContext` | Oui : `ChatTurn` (utilisateur, conversation) | Oui, par le jeton OAuth |
| Agit sur l'IHM (liens, carte Confirmer) | Par le `ToolContext` | Oui : `ChatTurn` recueille liens et propositions | Non : le client n'a pas nos écrans |
| Écriture | Proposer seulement | — | Jamais : lecture seule |
| Dans le POC | `EventSearchTool`, `EventProposalTool` | `ChatTurn` | `EventMcpTools.searchEvents` |

### Quel outil pour quelle question

![Arbre de décision : une IA externe passe par un serveur MCP chez qui a les données ; notre chat passe par un @Tool, vers l'API REST pour quelques lignes, vers un agrégat pour un calcul sur tout, par une proposition à confirmer pour une écriture, et relit une synthèse préparée la nuit](docs/synthese-decision.svg)

La première question est « qui demande ? », pas « quelle technologie ? ». Notre chat passe toujours par un
`@Tool` du back ; ce qui change ensuite, c'est la taille de la demande et le moment où elle est calculée.

### Qui fait quoi de chaque côté

![Côté Java/Angular : @Tool + ToolContext pour le chat, /mcp facultatif pour nos données propres, @Scheduled rare la nuit. Côté Core BigData : API REST (données et agrégats), serveur MCP avec les mêmes calculs, tâche de nuit dont l'API REST sert les résumés](docs/synthese-qui-fait-quoi.svg)

- Côté Java/Angular : les `@Tool` du chat, avec le `ToolContext`. Le `/mcp` du back n'a de sens que pour
  des données propres à l'appli ; une tâche de nuit (`@Scheduled`) aussi.
- Côté Core BigData : une seule logique (recherche, agrégats, résumés), servie par deux portes, l'API REST
  pour notre back et un serveur MCP pour les IA externes. C'est déjà le cas dans le POC : `EventMcpTools`
  et le chat appellent le même `EventSearchTool`.

### À la demande ou la nuit

![À la demande : question, @Tool avec ToolContext, requête ou agrégat chez Core BigData, réponse en quelques secondes. La nuit : planificateur, tâche de nuit par lots, LLM qui résume 100 lots, résumé stocké chez Core BigData et relu le jour par le chat](docs/synthese-demande-ou-nuit.svg)

À la demande, tout ce qui tient en quelques secondes : une requête ciblée ou un agrégat calculé par Core
BigData. La nuit, ce qui demande au LLM de lire beaucoup de données : le résultat est stocké, et le chat le
relit le jour comme n'importe quelle donnée.

### Tous les cas d'usage

| Cas d'usage | Quand | Côté Java/Angular | Côté Core BigData | MCP ? |
|---|---|---|---|---|
| Chercher quelques événements (« concerts à Rennes ce week-end ») | À la demande | `@Tool` de recherche + `ToolContext` (liens vers les fiches) | REST : recherche filtrée, 20 résultats max | Non |
| Résumer les prochains événements | À la demande | `@Tool upcomingEvents` | REST : liste bornée | Non |
| Graphique par ville ou par semaine | À la demande | `@Tool countEvents`, graphique dessiné par Angular | REST : agrégat | Non |
| Tags les plus fréquents sur 100 000 événements | À la demande | `@Tool topTags` | REST : comptage (`GROUP BY`) | Non |
| « Résume ce trimestre » | À la demande | `@Tool` qui reçoit totaux et échantillon | REST : totaux + environ 200 événements | Non |
| Résumé rédigé de tous les événements | La nuit, relu à la demande | `@Tool latestSummary` | Tâche de nuit, résumé servi par REST | Non |
| Créer, modifier, supprimer | À la demande, après Confirmer | `propose*` + `ToolContext` + carte à confirmer | REST en écriture, appelé après Confirmer | Jamais |
| Ouvrir une fiche, filtrer la liste | À la demande | Liens `ClientAction` via le `ToolContext` | Aucun | Non |
| Favoris, préférences (données de l'appli) | À la demande | `@Tool` local, base `poc` | Aucun | Non |
| Le Chat, ChatGPT ou un agent Mistral lisent les événements | À la demande | Rien | Serveur MCP, mêmes calculs que REST | Oui |
| Une IA externe lit des données propres à l'appli | À la demande | `/mcp` du back (lecture seule, OAuth) | Aucun | Oui |

`upcomingEvents`, `countEvents`, `topTags` et `latestSummary` sont des exemples : seuls la recherche, les
`propose*` et les liens existent dans le POC.

### Règles à garder

- Le LLM propose, l'utilisateur confirme : aucune écriture par un `@Tool` sans la carte Confirmer, aucune par
  MCP.
- Le `ToolContext` n'existe pas en MCP : l'utilisateur y est connu par le jeton OAuth, et il n'y a ni liens
  ni propositions.
- Une seule logique, plusieurs portes : REST, `@Tool` et MCP appellent le même service.
- Le LLM ne compte jamais et ne reçoit que des résultats bornés : quelques dizaines de lignes, des totaux,
  ou un résumé préparé la nuit.

## Le LLM propose, l'utilisateur décide

Le LLM lit directement (`searchEvents`), mais n'écrit jamais : créer, modifier ou supprimer un
événement passe par une confirmation dans la fenêtre de chat.

| Étape | Qui | Ce qui se passe |
|---|---|---|
| 1. Proposer | outil typé (`proposeEventCreation`, `…Update`, `…Deletion`) | Vérifie les **droits** de l'utilisateur connecté, valide, puis enregistre un `EventCommand` (données, pas de code) et un libellé construit par le serveur. Rien n'est modifié. Sans le droit : pas de proposition, le modèle explique le refus. |
| 2. Afficher | front | Carte Confirmer / Annuler (`actions` de la réponse). |
| 3. Décider | `POST /api/assistant/actions/{id}/confirm` | Le navigateur n'envoie que l'identifiant : la commande est relue côté serveur. Contrôles : même conversation, même utilisateur, non expirée (15 min), **usage unique** (comparer-et-écrire : un double clic reçoit 409). |
| 4. Exécuter | `EventActionExecutor` → `EventService` | Avec les droits de l'utilisateur : `@PreAuthorize` sur le service est le dernier rempart, quel que soit l'appelant. |
| 5. Tracer | table `pending_action` | Statut (`EXECUTED`, `FAILED`, `CANCELLED`), date et résultat gardés 24 h (`ASSISTANT_ACTION_RETENTION`) ; la décision est ajoutée à l'historique de la conversation. |
| 6. Suite | front | Liens sans confirmation (`ClientAction`) : « Afficher ces N événements » filtre la liste, « Voir l'événement » la fait défiler jusqu'à lui. |

### Comptes et droits

| Compte | Variables | Lire | Créer | Modifier / supprimer |
|---|---|---|---|---|
| `demo` | `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` | ✅ | ✅ | ❌ (refus expliqué par l'assistant) |
| `admin` | `POC_ADMIN_USER` / `POC_ADMIN_PASSWORD` | ✅ | ✅ | ✅ |

Comptes dans la table `app_user`, créés au premier démarrage à partir de `backend/.env` ; ensuite la base fait
foi (voir « Base de données »). Règles dans `EventPermissions` (comme event-finder : créer = USER,
modifier/supprimer = ADMIN).
La liste des événements reste lisible sans compte ; le chat exige d'être connecté (401 sinon).
Connexion par la page `/login` du back (session par cookie, jeton CSRF `XSRF-TOKEN` renvoyé par Angular).
Une conversation appartient à son utilisateur : un autre compte qui la réutilise reçoit 404.

## Base de données (PostgreSQL)

Tout ce qui doit survivre à un redémarrage est dans la base `poc` : PostgreSQL 17 du conteneur Docker
d'event-finder (port 5433, écoute locale), à côté de sa base `eventfinder`, à laquelle le POC ne touche pas.

```
base poc
 ├─ spring_session*       session de connexion (cookie SESSION)         changeset 001
 ├─ pending_action        actions proposées par le LLM + trace          changeset 002
 ├─ ai_session*           conversations du chat (Spring AI)             changeset 003
 ├─ app_user              comptes demo et admin                         changeset 004
 ├─ event                 événements (11 de démonstration au départ)    changesets 005, dml-001
 └─ oauth2_*              clients MCP, jetons, clé de signature         changeset 006
```

| Quoi | Comment |
|---|---|
| Schéma | Liquibase, changesets SQL dans `backend/src/main/resources/db/changelog` (comme event-finder), joués au démarrage. Un changeset appliqué ne se modifie plus : en ajouter un nouveau. |
| Accès | `JdbcClient` (SQL explicite) ; dépôts JDBC de Spring Session, Spring AI et Spring Authorization Server pour leurs tables. |
| Tests | PostgreSQL 17 jetable (Testcontainers, **Docker requis**), jamais la base du port 5433. |
| Événements | Table `event` : mêmes noms qu'event-finder quand le sens est le même ; date et heure séparées, ville et lieu en texte (event-finder : `start_date`, `city_id`, `venue_id`). |

Créer la base ailleurs (rôle propriétaire de sa base, mot de passe à reporter dans `DB_PASSWORD`) :

```powershell
docker exec -it event-finder-backend-postgres-1 psql -U eventfinder -d postgres -c "CREATE ROLE poc LOGIN PASSWORD '…'" -c "CREATE DATABASE poc OWNER poc"
```

Les 11 événements de démonstration sont datés le jour de la création de la base (aujourd'hui, samedi et
dimanche qui viennent…). Pour les recaler sur la semaine en cours, mêmes jours de la semaine :

```powershell
docker exec event-finder-backend-postgres-1 psql -U poc -d poc -c "UPDATE event SET event_date = event_date + 7 * ((current_date - created_at::date) / 7), created_at = created_at + make_interval(weeks => (current_date - created_at::date) / 7) WHERE source <> 'assistant'"
```

- Changer le mot de passe d'un compte : supprimer sa ligne de `app_user`, mettre le nouveau dans `backend/.env`,
  redémarrer (le compte est recréé).
- Clé de signature des jetons OAuth : dans `oauth2_signing_key`, partie privée chiffrée avec
  `POC_OAUTH_KEY_PASSWORD`. Ne plus changer ce mot de passe (sinon supprimer la ligne : les clients MCP se
  reconnectent).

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
4. L'utilisateur se connecte sur `/login` (compte `demo` ou `admin`), puis le client échange le code contre
   un jeton (PKCE S256 obligatoire), valable 1 h.

Clients enregistrés, autorisations, jetons et clé de signature sont en base : un client MCP connecté le reste
après un redémarrage du back (à condition que `POC_OAUTH_KEY_PASSWORD` soit renseigné).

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
(« Visit Site »). L'URL ngrok change à chaque lancement (plan gratuit) : il faut alors mettre à jour
`POC_PUBLIC_URL` et reconnecter le connecteur, les jetons étant liés à l'URL.

### Pour l'essayer en local

- Claude Code : `claude mcp add --transport http poc-evenements http://localhost:8080/mcp`, puis `/mcp`
  pour lancer la connexion OAuth dans le navigateur.
- MCP Inspector : `npx @modelcontextprotocol/inspector`, transport « Streamable HTTP », l'URL ci-dessus,
  puis les réglages d'authentification pour dérouler le parcours OAuth pas à pas.

## Lancer

1. Base : le conteneur PostgreSQL d'event-finder doit tourner (port 5433), avec la base `poc`
   (voir « Base de données »).
2. Secrets : copier `backend/.env.example` en `backend/.env` et renseigner `LLM_API_KEY`, `DB_PASSWORD`,
   `POC_OAUTH_KEY_PASSWORD`, et au premier démarrage `POC_OAUTH_PASSWORD` et `POC_ADMIN_PASSWORD`
   (mots de passe des comptes `demo` et `admin`, créés alors dans la base).
3. Back-end (port 8080) : `cd backend` puis `.\mvnw.cmd spring-boot:run`
4. Front-end (port 4200) : `cd frontend`, `npm install`, puis `npm start`
5. Ouvrir http://localhost:4200, « Se connecter » (`demo` ou `admin`), puis « Assistant IA ».
   Le proxy d'`ng serve` relaie `/api`, `/login` et `/logout` vers le back : même origine, cookie de session partagé.

Tests du back-end, sans LLM ni réseau (modèle scripté), sur un PostgreSQL jetable (Docker requis) :
`cd backend` puis `.\mvnw.cmd test`

## Configuration (variables d'environnement ou `backend/.env`)

| Variable | Défaut | Rôle |
|---|---|---|
| `LLM_API_KEY` | (vide) | Clé de llama-server (`--api-key`) |
| `LLM_BASE_URL` | `http://192.168.1.16:8091/v1` | URL de llama-server, terminée par `/v1` |
| `LLM_MODEL` | `local-model` | Nom du modèle (llama-server sert celui qu'il a chargé) |
| `LLM_MAX_CONCURRENT` | `2` | Appels simultanés au LLM, à aligner sur les slots (`-np`) |
| `LLM_TIMEOUT` | `PT2M` | Timeout d'un appel au LLM |
| `ASSISTANT_HISTORY_SIZE` | `10` | Messages d'historique renvoyés au modèle à chaque tour |
| `ASSISTANT_ACTION_RETENTION` | `PT24H` | Conservation de la trace des actions (`pending_action`) |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5433/poc` / `poc` / (vide) | Base PostgreSQL du POC |
| `MCP_ALLOWED_ORIGINS` | `http://localhost:*,http://127.0.0.1:*` | Origines de navigateur acceptées sur `/mcp` |
| `MCP_ALLOWED_HOSTS` | `localhost:*,127.0.0.1:*` | En-têtes `Host` acceptés sur `/mcp`, en plus de l'hôte de `POC_PUBLIC_URL` |
| `POC_PUBLIC_URL` | `http://localhost:8080` | URL publique du back (`https://…` derrière ngrok ou un proxy) |
| `POC_OAUTH_USER` / `POC_OAUTH_PASSWORD` | `demo` / (vide) | Compte `USER`, créé au premier démarrage (mot de passe alors obligatoire) |
| `POC_ADMIN_USER` / `POC_ADMIN_PASSWORD` | `admin` / (vide) | Compte `USER` + `ADMIN`, idem |
| `POC_OAUTH_REDIRECT_ORIGINS` | localhost, Claude, ChatGPT, Mistral | Redirections acceptées à l'enregistrement d'un client (`:*` tout port, `*.` tout sous-domaine) |
| `POC_OAUTH_ACCESS_TOKEN_TTL` | `PT1H` | Durée de vie des jetons d'accès |
| `POC_OAUTH_KEY_PASSWORD` | (vide) | Chiffre la clé de signature des jetons en base ; vide : clé temporaire, perdue au redémarrage |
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
  de proposition (création, modification, suppression), branchés sur `EventService`
  (`JdbcEventService`, table `event`).
- PostgreSQL pour tout ce qui était en mémoire (session, conversations, actions, comptes, événements, OAuth),
  schéma géré par Liquibase comme dans event-finder.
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

- Serveur d'autorisation de démonstration : deux comptes, pas d'écran de consentement (le client ne demande
  aucun scope), une seule clé de signature, sans rotation. En production : le fournisseur d'identité de
  l'entreprise et des scopes par outil.
- `mcp-security` est un projet communautaire en 0.1.x, non officiel. Son point d'entrée 401 écrit
  `resource_metadata` sans guillemets : il est remplacé ici (`ResourceMetadataEntryPoint`).
- Résultats d'outils à traiter comme non fiables par les clients : les vraies données viendront de
  sites tiers (risque d'injection de prompt chez le client).
- API du chat réservée au réseau local : derrière ngrok ou un proxy, `/api/**` répond 403 (adresse du
  client lue dans `X-Forwarded-For`), même connecté.
- Le petit modèle écrit parfois « Confirmer » en Markdown ou formule la proposition de façon
  ambiguë ; la carte d'action, elle, reste la référence.
- Réponses non streamées : l'utilisateur attend la réponse complète (4 à 17 s mesurées avec un outil).
- Le Markdown renvoyé par le modèle s'affiche brut (`**gras**`).
- Petit modèle (4B) : il calcule mal les dates, d'où le calendrier des 7 prochains jours injecté dans
  les instructions. Les réponses restent à surveiller.
- Événements de démonstration datés à la création de la base : à recaler de temps en temps (voir
  « Base de données »).
