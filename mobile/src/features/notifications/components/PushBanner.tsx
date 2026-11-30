import React from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Icon, IconButton } from '../../../components';
import { colors, radius, shadows, spacing, typography } from '../../../theme';
import { PushNotification } from '../../../types';

interface Props {
  push: PushNotification;
  onPress: () => void;
  onDismiss: () => void;
}

/** A push that arrived while the app was open, shown over the current screen. */
export function PushBanner({ push, onPress, onDismiss }: Props) {
  const insets = useSafeAreaInsets();
  return (
    <View style={[styles.wrap, { top: insets.top + spacing.sm }]} accessibilityLiveRegion="polite">
      <Pressable style={styles.body} onPress={onPress} accessibilityRole="button">
        <Icon name="notifications-outline" size={22} />
        <View style={styles.flex}>
          <Text style={typography.h3} numberOfLines={1}>{push.title}</Text>
          <Text style={typography.muted} numberOfLines={2}>{push.body}</Text>
        </View>
      </Pressable>
      <IconButton name="close" accessibilityLabel="Dismiss notification" onPress={onDismiss} />
    </View>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  wrap: {
    position: 'absolute',
    left: spacing.md,
    right: spacing.md,
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.sm,
    padding: spacing.md,
    borderRadius: radius.lg,
    backgroundColor: colors.background,
    borderWidth: 1,
    borderColor: colors.border,
    ...shadows.card,
  },
  body: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: spacing.md },
});
