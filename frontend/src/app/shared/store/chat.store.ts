import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { catchError, exhaustMap, mergeMap, of, pipe, tap } from 'rxjs';
import {
  ActionDecision,
  ActionState,
  ChatAction,
  ChatMessage,
  ClientAction,
  Status,
} from '../../models/message.model';
import { ChatService } from '../services/chat.service';
import { AuthStore } from './auth.store';

type ChatState = {
  messages: ChatMessage[];
  conversationId: string | null;
  inputValue: string;
  sending: boolean;
  /** Incrémenté à chaque réponse : la liste des événements se recharge (une action a pu la modifier). */
  answers: number;
  open: boolean;
  collapsed: boolean;
};

const createMessageId = (): string =>
  typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random()}`;

/** Message lisible pour l'utilisateur ; le back renvoie ses erreurs au format ProblemDetail. */
const errorMessage = (error: unknown): string => {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0) {
      return 'Le serveur ne répond pas.';
    }
    if (error.status === 401) {
      return 'Votre session a expiré : reconnectez-vous.';
    }
    if (typeof error.error?.detail === 'string') {
      return error.error.detail;
    }
  }
  return 'Désolé, une erreur est survenue. Réessayez dans un instant.';
};

const assistantMessage = (content: string, status: Status, links: ClientAction[] = []): ChatMessage => ({
  messageId: createMessageId(),
  content,
  status,
  sender: 'assistant',
  links,
});

export const ChatStore = signalStore(
  { providedIn: 'root' },
  withState<ChatState>({
    messages: [],
    conversationId: null,
    inputValue: '',
    sending: false,
    answers: 0,
    open: false,
    collapsed: false,
  }),
  withMethods((store, chatService = inject(ChatService), authStore = inject(AuthStore)) => {
    /** Change l'état d'une action affichée dans le fil de discussion. */
    const setActionState = (actionId: string, state: ActionState) =>
      patchState(store, {
        messages: store.messages().map((message) =>
          message.actions?.some((action) => action.id === actionId)
            ? {
                ...message,
                actions: message.actions.map((action) =>
                  action.id === actionId ? { ...action, state } : action,
                ),
              }
            : message,
        ),
      });

    return {
      setInputValue: (value: string) => patchState(store, { inputValue: value }),

      toggleOpen: () => patchState(store, { open: !store.open(), collapsed: false }),

      closeWidget: () => patchState(store, { open: false }),

      toggleCollapsed: () => patchState(store, { collapsed: !store.collapsed() }),

      /** Repart d'une conversation vide : le back attribuera un nouvel identifiant. */
      newConversation: () => patchState(store, { messages: [], conversationId: null }),

      sendMessage: rxMethod<string>(
        pipe(
          tap((text) =>
            patchState(store, {
              messages: [
                ...store.messages(),
                { messageId: createMessageId(), content: text, status: Status.COMPLETE, sender: 'user' },
              ],
              inputValue: '',
              sending: true,
            }),
          ),
          // Ignore un nouvel envoi tant que la réponse précédente n'est pas arrivée.
          exhaustMap((text) =>
            chatService.sendMessage(text, store.conversationId()).pipe(
              tap((response) =>
                patchState(store, {
                  conversationId: response.conversationId,
                  messages: [
                    ...store.messages(),
                    {
                      messageId: response.messageId,
                      content: response.content,
                      status: response.status,
                      sender: 'assistant',
                      actions: (response.actions ?? []).map(
                        (action): ChatAction => ({ ...action, state: 'pending' }),
                      ),
                      links: response.links ?? [],
                    },
                  ],
                  sending: false,
                  answers: store.answers() + 1,
                }),
              ),
              catchError((error: unknown) => {
                authStore.signedOut(error);
                // Conversation inconnue (back redémarré, autre utilisateur) : le message suivant en ouvrira une autre.
                // MOCK-CIBLE:spring-ai-session — À GARDER : avec les conversations dans PostgreSQL, le redémarrage ne
                // les perd plus, mais ce 404 reste possible (conversation expirée ou d'un autre utilisateur).
                // Bloc principal : backend/src/main/java/org/example/poc/config/SessionConfig.java
                const lost = error instanceof HttpErrorResponse && error.status === 404;
                patchState(store, {
                  messages: [...store.messages(), assistantMessage(errorMessage(error), Status.ERROR)],
                  sending: false,
                  conversationId: lost ? null : store.conversationId(),
                });
                return of(null);
              }),
            ),
          ),
        ),
      ),

      /** Confirme ou annule une action proposée par le LLM : seul ce clic l'exécute côté serveur. */
      decideAction: rxMethod<{ action: ChatAction; decision: ActionDecision }>(
        pipe(
          mergeMap(({ action, decision }) => {
            const conversationId = store.conversationId();
            if (action.state !== 'pending' || !conversationId) {
              return of(null);
            }
            setActionState(action.id, 'running');
            return chatService.decideAction(action.id, decision, conversationId).pipe(
              tap((result) => {
                const state: ActionState =
                  decision === 'cancel' ? 'cancelled' : result.success ? 'confirmed' : 'failed';
                setActionState(action.id, state);
                patchState(store, {
                  messages: [
                    ...store.messages(),
                    assistantMessage(
                      result.message,
                      result.success ? Status.COMPLETE : Status.ERROR,
                      result.next ?? [],
                    ),
                  ],
                  answers: store.answers() + 1,
                });
              }),
              catchError((error: unknown) => {
                authStore.signedOut(error);
                const unavailable = error instanceof HttpErrorResponse && error.status === 409;
                setActionState(action.id, unavailable ? 'unavailable' : 'pending');
                patchState(store, {
                  messages: [...store.messages(), assistantMessage(errorMessage(error), Status.ERROR)],
                });
                return of(null);
              }),
            );
          }),
        ),
      ),
    };
  }),
);
