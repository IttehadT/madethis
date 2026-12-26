/*
 * update: The account, DNS and handle screens share a same-origin JSON client.
 * Links arrive as a URL fragment, which stays in the browser.
 * Before Angular starts routing, capture a recognized proof in memory.
 * Replace the history entry so copying the page URL cannot share the proof.
 * The first mutation fetches a CSRF proof and later writes on this page reuse it.
 * The browser carries the HttpOnly cookie itself. We never read or store it.
 * A failed request stays failed until the visitor chooses to submit again.
 */
import { HttpClient, HttpErrorResponse } from '@angular/common/http'; // Typed JSON transport and safe failure status.
import { inject, Injectable } from '@angular/core'; // Share one instance across the feature.
import { firstValueFrom } from 'rxjs'; // Convert one HTTP response to an awaitable promise.

let proof = ''; // In-memory only. Refreshing requires reopening the original link.

/** Remove a private fragment before any routing or data loading. */
export function captureLink(): void {
  const match = /^#(verify-email|reset-password|change-email)=([A-Za-z0-9_-]{43})$/.exec(
    location.hash,
  );
  if (!match) return; // Ordinary navigation contains no secret.
  proof = match[2]; // Only the URL-safe token belongs in a later POST.
  history.replaceState(null, '', '/account/' + match[1]); // No automatic confirmation on GET.
}

@Injectable({ providedIn: 'root' })
export class AccountApi {
  private readonly http = inject(HttpClient); // Use the configured same-origin client.
  private csrf?: Promise<{ token: string }>; // Only this page can share the masked session proof.

  private requestToken(): Promise<{ token: string }> {
    // Concurrent clicks can share one request. A failed read never poisons the next explicit attempt.
    this.csrf ??= this.get<{ token: string }>('csrf').catch((error) => {
      this.csrf = undefined;
      throw error;
    });
    return this.csrf;
  }

  /** Resolve fixed feature paths before sending a session proof to this installation. */
  private endpoint(action: string): string {
    // update: Keep account email changes under auth. Only explicit mailbox actions use me.
    if (action === 'media') return '/api/v1/me/media'; // update: A raw File carries a bounded image, never its name.
    if (action === 'cv' || action.startsWith('cv/')) return '/api/v1/me/' + action; // update: Use the same session proof for private draft saves.
    if (action === 'public/reports' || action.startsWith('admin/')) return '/api/v1/' + action;
    if (action.startsWith('webmail/')) return '/api/v1/me/' + action.slice(8);
    if (action.startsWith('connections')) return '/api/v1/me/' + action; // update: Session-only MCP controls.
    if (action === 'domain') return '/api/v1/me/domain'; // update: Read or confirm one reviewed change.
    if (action === 'preview') return '/api/v1/me/domain/preview'; // Only a preview is stored in the session.
    if (action === 'dashboard') return '/api/v1/me'; // Private website summary.
    if (action === 'release') return '/api/v1/me/handle/release'; // update: Explicit reauthenticated removal.
    if (action === 'claim') return '/api/v1/handles'; // Claim by authenticated session.
    return '/api/v1/auth/' + action; // Existing credential actions stay under auth.
  }

  /** Read a private response without requesting a new session. */
  get<T>(action: string): Promise<T> {
    return firstValueFrom(this.http.get<T>(this.endpoint(action), { timeout: 6000 }));
  }

  /** A mutation is submitted once with the CSRF proof belonging to its current session. */
  post<T = void>(action: string, body: object): Promise<T> {
    return this.write<T>('POST', action, body);
  }

  /** Confirm only the preview ID held by the current browser session. */
  confirmDomain(previewId: string): Promise<{ revision: number }> {
    return this.write('PUT', 'domain', { previewId, confirmed: true });
  }

  async write<T = void>(
    method: 'POST' | 'PUT' | 'PATCH' | 'DELETE',
    action: string,
    body: object,
    requestKey?: string, // update: Only a deliberate send has an idempotency key.
  ): Promise<T> {
    const csrf = await this.requestToken(); // A new page always checks its current cookie.
    try {
      return await firstValueFrom(
        this.http.request<T>(method, this.endpoint(action), {
          body, // update: Preview and confirmation share CSRF and timeout handling.
          headers: requestKey
            ? { 'X-CSRF-TOKEN': csrf.token, 'Idempotency-Key': requestKey }
            : { 'X-CSRF-TOKEN': csrf.token },
          timeout: 10000,
        }),
      );
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 403) this.csrf = undefined; // Fresh proof on the next click.
      throw error; // Never retry a mutation automatically.
    } finally {
      if (action === 'login' || action === 'provider/finish' || action === 'reset')
        this.csrf = undefined;
    }
  }

  /** Logout ends with a 303 redirect and an HTML homepage. Read it as text. */
  async logout(): Promise<void> {
    const csrf = await this.requestToken();
    this.csrf = undefined; // Logout invalidates the underlying session.
    await firstValueFrom(
      this.http.post(
        '/api/v1/auth/logout',
        {},
        {
          headers: { 'X-CSRF-TOKEN': csrf.token },
          responseType: 'text',
          timeout: 10000,
        },
      ),
    );
    location.replace('/'); // Leave private settings out of the current history entry.
  }

  /** Only an explicit form submission may release the link to the server. */
  async redeem(action: string, password: string): Promise<void> {
    await this.post(
      action,
      action === 'email/confirm' ? { token: proof } : { token: proof, password },
    );
    proof = ''; // Discard the secret after success.
  }

  /** Translate known outcomes to safe instructions without rendering server details. */
  explain(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'Please try again.';
    switch (error.status) {
      case 400:
        return 'Check your details or request a fresh link.';
      case 401:
        return 'Check your sign-in details and try again.';
      case 403:
        return 'Your session has changed. Sign in again.';
      case 409:
        return 'This change is unavailable. Check your account and sign-in methods.';
      case 428:
        return 'Confirm your identity again before making this change.';
      case 429:
        return 'Too many attempts. Wait a minute and try again.';
      case 503:
        return 'This service is temporarily unavailable. Please try again later.';
      default:
        return 'We could not complete that request. Please try again.';
    }
  }
}
