import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { ActionDecision, ActionResult, AssistantResponse } from '../../models/message.model';

/** URL relative : en développement, le proxy d'ng serve la redirige vers le back (proxy.conf.json). */
const BASE = '/api/assistant';

@Injectable({ providedIn: 'root' })
export class ChatService {
  private readonly http = inject(HttpClient);

  sendMessage(message: string, conversationId: string | null): Observable<AssistantResponse> {
    return this.http.post<AssistantResponse>(`${BASE}/chat`, { conversationId, message });
  }

  /** N'envoie que l'identifiant de l'action : le back relit lui-même ce qu'elle doit faire. */
  decideAction(actionId: string, decision: ActionDecision, conversationId: string): Observable<ActionResult> {
    return this.http.post<ActionResult>(
      `${BASE}/actions/${encodeURIComponent(actionId)}/${decision}`,
      { conversationId },
    );
  }
}
