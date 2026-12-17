import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterRenderEffect,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActionDecision, ActionState, ActionType, ChatAction, ClientAction } from '../../models/message.model';
import { IconComponent } from '../../shared/components/icon/icon.component';
import { AuthStore } from '../../shared/store/auth.store';
import { ChatStore } from '../../shared/store/chat.store';
import { EventViewStore } from '../../shared/store/event-view.store';

interface WidgetPosition {
  left: number;
  bottom: number;
}

interface WidgetSize {
  width: number;
  height: number;
}

const DEFAULT_POSITION: WidgetPosition = { left: 20, bottom: 20 };
const DEFAULT_SIZE: WidgetSize = { width: 400, height: 560 };
const MIN_WIDTH = 320;
const MAX_WIDTH = 720;
const MIN_HEIGHT = 360;
const MAX_HEIGHT = 800;

const SUGGESTIONS = [
  'Quels concerts ce week-end à Rennes ?',
  'Il se passe quoi à Nantes dimanche ?',
  "Crée un concert « Jazz au sous-sol » samedi à 21h à l'Ubu, à Rennes",
];

const ACTION_KIND: Record<ActionType, string> = {
  CREATE_EVENT: 'Création',
  UPDATE_EVENT: 'Modification',
  DELETE_EVENT: 'Suppression',
};

const ACTION_STATE_LABEL: Record<ActionState, string> = {
  pending: 'En attente',
  running: 'En cours…',
  confirmed: 'Confirmée',
  cancelled: 'Annulée',
  failed: 'Échec',
  unavailable: "N'est plus disponible",
};

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

@Component({
  selector: 'app-chat-widget',
  imports: [FormsModule, IconComponent],
  templateUrl: './chat-widget.component.html',
  styleUrl: './chat-widget.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ChatWidgetComponent {
  protected readonly chatStore = inject(ChatStore);
  protected readonly authStore = inject(AuthStore);
  private readonly eventView = inject(EventViewStore);
  protected readonly suggestions = SUGGESTIONS;
  protected readonly actionKind = ACTION_KIND;
  protected readonly actionStateLabel = ACTION_STATE_LABEL;

  private readonly panelRef = viewChild<ElementRef<HTMLDivElement>>('panel');
  private readonly bodyRef = viewChild<ElementRef<HTMLDivElement>>('body');

  protected readonly messages = this.chatStore.messages;
  protected readonly inputValue = this.chatStore.inputValue;
  protected readonly sending = this.chatStore.sending;

  private readonly position = signal<WidgetPosition | null>(null);
  protected readonly size = signal<WidgetSize>(DEFAULT_SIZE);
  protected readonly effectivePosition = computed(() => this.position() ?? DEFAULT_POSITION);

  private dragState: { startX: number; startY: number; startLeft: number; startBottom: number } | null = null;
  private resizeState: { startX: number; startY: number; startWidth: number; startHeight: number } | null = null;

  constructor() {
    // Fait défiler jusqu'au dernier message à chaque nouveau message.
    afterRenderEffect(() => {
      this.messages();
      this.sending();
      const body = this.bodyRef()?.nativeElement;
      if (body) {
        body.scrollTop = body.scrollHeight;
      }
    });
    // Retire les écouteurs globaux si le composant disparaît pendant un glisser-déposer.
    inject(DestroyRef).onDestroy(() => {
      this.onDragEnd();
      this.onResizeEnd();
    });
  }

  /** Lien de navigation : exécuté ici, sans appel au back ni confirmation. */
  openLink(link: ClientAction): void {
    this.eventView.apply(link);
  }

  decide(action: ChatAction, decision: ActionDecision): void {
    this.chatStore.decideAction({ action, decision });
  }

  sendMessage(text = this.inputValue()): void {
    const trimmed = text.trim();
    if (trimmed && !this.sending()) {
      this.chatStore.sendMessage(trimmed);
    }
  }

  onKeyDown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.sendMessage();
    }
  }

  onDragStart(event: MouseEvent): void {
    if ((event.target as HTMLElement).closest('button')) {
      return;
    }
    event.preventDefault();
    this.ensurePositionFromPanel();
    const current = this.effectivePosition();
    this.dragState = {
      startX: event.clientX,
      startY: event.clientY,
      startLeft: current.left,
      startBottom: current.bottom,
    };
    window.addEventListener('mousemove', this.onDragMove);
    window.addEventListener('mouseup', this.onDragEnd);
  }

  private readonly onDragMove = (event: MouseEvent): void => {
    if (!this.dragState) {
      return;
    }
    const deltaX = event.clientX - this.dragState.startX;
    const deltaY = event.clientY - this.dragState.startY;
    const { width, height } = this.size();
    const left = clamp(this.dragState.startLeft + deltaX, 0, Math.max(window.innerWidth - width, 0));
    const bottom = clamp(this.dragState.startBottom - deltaY, 0, Math.max(window.innerHeight - height, 0));
    this.position.set({ left, bottom });
  };

  private readonly onDragEnd = (): void => {
    this.dragState = null;
    window.removeEventListener('mousemove', this.onDragMove);
    window.removeEventListener('mouseup', this.onDragEnd);
  };

  onResizeStart(event: MouseEvent): void {
    event.preventDefault();
    event.stopPropagation();
    this.ensurePositionFromPanel();
    this.resizeState = {
      startX: event.clientX,
      startY: event.clientY,
      startWidth: this.size().width,
      startHeight: this.size().height,
    };
    window.addEventListener('mousemove', this.onResizeMove);
    window.addEventListener('mouseup', this.onResizeEnd);
  }

  private readonly onResizeMove = (event: MouseEvent): void => {
    if (!this.resizeState) {
      return;
    }
    const deltaX = event.clientX - this.resizeState.startX;
    const deltaY = event.clientY - this.resizeState.startY;
    const width = clamp(this.resizeState.startWidth + deltaX, MIN_WIDTH, MAX_WIDTH);
    const height = clamp(this.resizeState.startHeight - deltaY, MIN_HEIGHT, MAX_HEIGHT);
    this.size.set({ width, height });
  };

  private readonly onResizeEnd = (): void => {
    this.resizeState = null;
    window.removeEventListener('mousemove', this.onResizeMove);
    window.removeEventListener('mouseup', this.onResizeEnd);
  };

  private ensurePositionFromPanel(): void {
    const panel = this.panelRef()?.nativeElement;
    if (this.position() || !panel) {
      return;
    }
    const rect = panel.getBoundingClientRect();
    this.position.set({ left: rect.left, bottom: window.innerHeight - rect.bottom });
  }
}
