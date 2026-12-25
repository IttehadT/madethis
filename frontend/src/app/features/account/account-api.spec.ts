/*
 * These tests use Angular's in-memory HTTP transport to count real client calls.
 * The first write requests a masked CSRF value for the current page.
 * Another write can reuse the value while the session is unchanged.
 * A failed CSRF check must discard the cached value but never repeat the POST.
 * A successful login rotates the cookie, requiring a fresh proof too.
 * Synthetic markers let the test inspect headers without using actual secrets.
 */
import { provideHttpClient } from '@angular/common/http'; // Standard HTTP client.
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing'; // Intercept all network traffic.
import { TestBed } from '@angular/core/testing'; // Create a fresh injector per test.
import { AccountApi } from './account-api'; // Exercise the actual client.
import { vi } from 'vitest'; // Wait for asynchronous requests without artificial sleeps.

describe('Account request proof', () => {
  it('uses one proof per session and never replays a rejected write', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const api = TestBed.inject(AccountApi);
    const root = '/api/v1/auth/';
    const initial = api.post('register', {});
    http.expectOne(root + 'csrf').flush({ token: 'one' }); // Supply a synthetic masked token.
    await vi.waitFor(() => http.expectOne(root + 'register').flush(null)); // Let the promise chain advance.
    await initial;
    const second = api.post('resend', {});
    const denial = expect(second).rejects.toMatchObject({ status: 403 }); // Observe the error before flushing it.
    await vi.waitFor(() => {
      const write = http.expectOne(root + 'resend');
      expect(write.request.headers.get('X-CSRF-TOKEN')).toBe('one');
      write.flush(null, { status: 403, statusText: 'Denied' });
    });
    await denial;
    http.verify(); // Neither a second read nor an automatic POST occurred.
    const signIn = api.post('login', {});
    http.expectOne(root + 'csrf').flush({ token: 'two' }); // Rejected proof was discarded.
    await vi.waitFor(() => http.expectOne(root + 'login').flush(null));
    await signIn;
    const change = api.post('reauth', {});
    http.expectOne(root + 'csrf').flush({ token: 'three' }); // Login rotated the session.
    await vi.waitFor(() => http.expectOne(root + 'reauth').flush(null));
    await change;
    // update: The confirmation carries only the approved preview ID. The provider never sees this browser.
    const dns = api.confirmDomain('preview');
    await vi.waitFor(() => {
      const request = http.expectOne('/api/v1/me/domain');
      expect(request.request.method).toBe('PUT');
      expect(request.request.headers.get('X-CSRF-TOKEN')).toBe('three');
      expect(request.request.body).toEqual({ previewId: 'preview', confirmed: true });
      request.flush({ revision: 2, state: 'PENDING' }, { status: 202, statusText: 'Accepted' });
    });
    expect((await dns).revision).toBe(2);
    http.verify(); // No unplanned network requests.
  });
});
