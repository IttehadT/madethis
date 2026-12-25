/*
 * The browser starts running our Angular code here.
 * index.html provides an empty app-root element.
 * App describes what should appear inside it.
 * appConfig tells Angular which shared services to prepare.
 * A failed start reports a short message without dumping the error object.
 */
// Bootstrap the standalone root. Never log a response body or installation details.
import { bootstrapApplication } from '@angular/platform-browser'; // Load Angular's startup function.
import { appConfig } from './app/app.config'; // Use this workspace's providers.
import { App } from './app/app'; // Import the root component class.

bootstrapApplication(App, appConfig).catch(() => console.error('Application startup failed.')); // A rejected promise calls catch.
