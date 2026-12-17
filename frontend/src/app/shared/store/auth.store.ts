import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { patchState, signalStore, withHooks, withMethods, withState } from '@ngrx/signals';
import { CurrentUser } from '../../models/message.model';

type AuthState = {
  /** null : personne n'est connecté (ou on ne le sait pas encore, voir checked). */
  user: CurrentUser | null;
  checked: boolean;
};

/**
 * L'utilisateur connecté, d'après GET /api/me.
 * La connexion se fait sur la page /login de Spring Security (via le proxy d'ng serve) : session par cookie.
 */
// MOCK-CIBLE:spring-session — RIEN À CHANGER ici : avec Spring Session JDBC le cookie s'appelle SESSION au lieu de
// JSESSIONID, mais le front ne le lit jamais (HttpOnly) ; /api/me, /login et /logout restent les mêmes.
// Bloc principal : backend/src/main/java/org/example/poc/security/AccountsConfig.java
export const AuthStore = signalStore(
  { providedIn: 'root' },
  withState<AuthState>({ user: null, checked: false }),
  withMethods((store, http = inject(HttpClient)) => ({
    /** Lit l'utilisateur ; l'appel pose aussi le cookie XSRF-TOKEN qu'Angular renverra sur les POST. */
    load(): void {
      http.get<CurrentUser>('/api/me').subscribe({
        next: (user) => patchState(store, { user, checked: true }),
        error: () => patchState(store, { user: null, checked: true }),
      });
    },

    /** Page de connexion du back ; après connexion, Spring revient sur la page d'accueil du front. */
    // MOCK-CIBLE:comptes — option B seulement (fournisseur d'identité) : remplacer '/login' par
    // '/oauth2/authorization/<id-du-fournisseur>', et ajouter /oauth2 et /login/oauth2 dans frontend/proxy.conf.json.
    // Bloc principal : backend/src/main/java/org/example/poc/security/AccountsConfig.java
    login(): void {
      window.location.assign('/login');
    },

    logout(): void {
      http.post('/logout', null).subscribe({
        complete: () => patchState(store, { user: null }),
        error: () => patchState(store, { user: null }),
      });
    },

    /** Le back a répondu 401 : la session a expiré ou le back a redémarré. */
    signedOut(error: unknown): boolean {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        patchState(store, { user: null });
        return true;
      }
      return false;
    },
  })),
  withHooks({
    onInit(store) {
      store.load();
    },
  }),
);
