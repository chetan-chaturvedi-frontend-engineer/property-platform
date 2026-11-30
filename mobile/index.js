/**
 * @format
 */

import { AppRegistry } from 'react-native';
import App from './App';
import { name as appName } from './app.json';
import { pushService } from './src/services/pushService';

// Must be registered outside React, before the app, for messages that arrive in the background.
pushService.registerBackgroundHandler();

AppRegistry.registerComponent(appName, () => App);
