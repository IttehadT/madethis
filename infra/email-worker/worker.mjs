/*
 * Cloudflare calls email() once per received envelope.
 * Use only the installation's configured HTTPS API and a Worker secret.
 * Resolve the actual envelope address, independent of untrusted MIME headers.
 * Stream a bounded message once. Larger originals can still be forwarded.
 * A permit from Spring protects against retrying a confirmed forward.
 * Do not log the source, destination, credentials or message contents.
 * Throw on transient failures so the provider can handle the failure.
 */
export default {
  async email(message, env) {
    const host = env.BASE_DOMAIN; // Deployment copies the existing installation domain.
    if (!/^[a-z0-9.-]+$/.test(host) || !host.includes('.') || !env.MAIL_WORKER_SHARED_SECRET) {
      throw new Error('Mail configuration unavailable');
    }
    const event = crypto.randomUUID(); // Stable for every request in this event.
    const recipient = message.to;
    if (!/^[a-z0-9-]{3,32}$/.test(recipient.split('@')[0]) || recipient !== recipient.split('@')[0]+'@'+host) {
      message.setReject('Unknown recipient');
      return;
    }
    async function post(path, extra = {}, body = null) {
      const response = await fetch('https://'+host+'/internal/mail/'+path, {
        method:'POST', redirect:'error', signal:AbortSignal.timeout(8000), body,
        headers:{'X-Mail-Key':env.MAIL_WORKER_SHARED_SECRET,'X-Mail-Time':String(Date.now()),
          'X-Envelope-To':recipient,'X-Event-Id':event,...extra},
      });
      if (response.status===410 && path==='resolve') return null;
      if (response.status===409 && path==='forward-status') return {stale:true};
      if (!response.ok) throw new Error('Mail service temporarily unavailable');
      return response.json();
    }
    let route = await post('resolve'); // Never cache a destination across messages.
    if (!route) { message.setReject('Unknown recipient'); return; }
    const binding = {'X-Route-Revision':String(route.revision)};
    const large = message.rawSize > 2097152;
    await post('inbound',{...binding,'X-Envelope-From':message.from || 'unknown@invalid.invalid',
      'X-Oversize':String(large)},large ? null : message.raw);
    // A stale permit may be refreshed once. Never replay the raw message or switch destinations.
    async function report(state) {
      const headers = {...binding,'X-Forward-State':state};
      let result = await post('forward-status',headers);
      if (!result.stale) return result;
      const refreshed = await post('resolve');
      if (!refreshed || refreshed.revision!==route.revision || refreshed.destination!==route.destination) {
        throw new Error('Mail route changed');
      }
      route = refreshed;
      result = await post('forward-status',headers);
      if (result.stale) throw new Error('Route expired');
      return result;
    }
    const start = await report('FORWARDING');
    if (!start.permit) return;
    try {
      await message.forward(route.destination); // Only the server-verified inbox.
    } catch {
      await report('UNCERTAIN');
      throw new Error('Forwarding outcome unknown');
    }
    await report('FORWARDED');
  },
};
