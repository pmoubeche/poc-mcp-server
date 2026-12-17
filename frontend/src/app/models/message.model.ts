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

/** Réponse de POST /api/assistant/chat. */
export interface AssistantResponse {
  conversationId: string;
  messageId: string;
  content: string;
  actions: AssistantAction[];
  status: Status;
}

/** Réponse de POST /api/assistant/actions/{id}/confirm|cancel. */
export interface ActionResult {
  success: boolean;
  message: string;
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
}
