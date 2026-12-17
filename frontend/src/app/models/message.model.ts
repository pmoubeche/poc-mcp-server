export enum Status {
  COMPLETE = 'COMPLETE',
  ERROR = 'ERROR',
}

export type ActionType = 'CREATE_EVENT' | 'UPDATE_EVENT' | 'DELETE_EVENT';

/** Action proposée par le LLM : rien n'est exécuté tant que l'utilisateur ne l'a pas confirmée. */
export interface AssistantAction {
  id: string;
  type: ActionType;
  label: string;
}

/**
 * Lien exécuté par le front seul, sans confirmation : il ne fait qu'afficher.
 * SHOW_EVENTS : ne garder que ces événements dans la liste ; SHOW_EVENT : montrer celui-ci.
 */
export interface ClientAction {
  type: 'SHOW_EVENTS' | 'SHOW_EVENT';
  label: string;
  eventIds: number[];
}

/** Réponse de POST /api/assistant/chat. */
export interface AssistantResponse {
  conversationId: string;
  messageId: string;
  content: string;
  actions: AssistantAction[];
  links: ClientAction[];
  status: Status;
}

/** Réponse de POST /api/assistant/actions/{id}/confirm|cancel. */
export interface ActionResult {
  success: boolean;
  message: string;
  /** Liens de suite, par exemple « Voir l'événement » après une création. */
  next: ClientAction[];
}

/** Réponse de GET /api/me : l'utilisateur connecté et ce qu'il peut faire faire à l'assistant. */
export interface CurrentUser {
  name: string;
  rights: string[];
}

export type ActionDecision = 'confirm' | 'cancel';

export type ActionState = 'pending' | 'running' | 'confirmed' | 'cancelled' | 'failed' | 'unavailable';

export interface ChatAction extends AssistantAction {
  state: ActionState;
}

export type ChatSender = 'user' | 'assistant';

export interface ChatMessage {
  messageId: string;
  content: string;
  status: Status;
  sender: ChatSender;
  actions?: ChatAction[];
  links?: ClientAction[];
}
