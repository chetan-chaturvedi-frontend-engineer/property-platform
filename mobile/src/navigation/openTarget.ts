import type { NotificationTarget } from '../utils/notificationRoute';

/** The part of a navigator this needs: a screen's `navigation` and the container ref both have it. */
interface Navigator {
  navigate: (...args: never[]) => void;
}

export function openTarget(navigator: Navigator, target: NotificationTarget): void {
  // The union is checked where the target is built; navigate() cannot correlate its two arguments.
  const navigate = navigator.navigate as (screen: string, params?: object) => void;
  navigate(target.screen, target.params);
}
