// Bootstrap the standalone root. Never log a response body or installation details.
import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';

bootstrapApplication(App, appConfig).catch(() => console.error('Application startup failed.'));
