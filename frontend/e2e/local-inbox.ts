/*
 * Native browser exercises need email confirmation without a cloud sender.
 * The loopback-only inbox returns links for synthetic test accounts.
 * Look for the exact recipient and requested action in the newest messages.
 * Keep raw proofs out of console output and failed assertion messages.
 * Reconstruct the destination on the controlled local test origin.
 * The gateway intentionally blocks this route, so these exercises use port 4200.
 */
import { expect, type APIRequestContext } from '@playwright/test'; // Poll an isolated request client.

/** Wait for an asynchronous test delivery and keep only the link fragment. */
export async function link(
  request: APIRequestContext,
  address: string,
  action: string,
): Promise<string> {
  let fragment = ''; // Keep secrets out of expected output and assertion text.
  await expect
    .poll(async () => {
      const response = await request.get('http://127.0.0.1:8081/dev/mail', {
        headers: { 'X-Local-Inbox': 'preview' },
      });
      const mail = (await response.text())
        .split('\n\n---\n\n')
        .reverse()
        .find((m) => m.startsWith('To: ' + address + '\n') && m.includes('#' + action + '='));
      fragment = mail?.split('#')[1]?.split('\n')[0] ?? ''; // Use only the fragment on our controlled local origin.
      return fragment.length > 0;
    })
    .toBe(true);
  return '/#' + fragment;
}
