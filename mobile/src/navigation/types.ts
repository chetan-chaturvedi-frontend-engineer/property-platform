import type { NavigatorScreenParams } from '@react-navigation/native';
import type { NativeStackScreenProps } from '@react-navigation/native-stack';
import { OtpPurpose } from '../types';

export type RootStackParamList = {
  BuyerTabs: undefined;
  SellerTabs: NavigatorScreenParams<SellerTabParamList> | undefined;
  // Auth
  Login: { identifier?: string; notice?: string } | undefined;
  Register: undefined;
  VerifyOtp: { identifier: string; purpose: OtpPurpose };
  ForgotPassword: { identifier?: string } | undefined;
  ResetPassword: { identifier: string };
  Faq: undefined;
  // Buyer
  PropertyDetails: { id: string };
  ApartmentDetails: { id: string };
  ScheduleVisit: { id: string };
  SiteVisit: { id: string };
  VirtualTour: { id: string };
  Bookings: undefined;
  Compare: undefined;
  Notifications: undefined;
  RecentlyViewed: undefined;
  Settings: undefined;
  Filters: undefined;
  EmiCalculator: undefined;
  /** An existing conversation (`id`), or an enquiry about a property (`propertyId`) found or created on first send. */
  Chat: { id?: string; propertyId?: number; title: string; subtitle?: string };
  Legal: { doc: 'privacy' | 'terms' };
  DeleteAccount: undefined;
  ChangePassword: undefined;
  EditProfile: undefined;
  // Seller
  SellerRegistration: undefined;
  AddProperty: undefined;
  Published: undefined;
  SellerPropertyDetails: { id: string };
};

export type BuyerTabParamList = {
  Home: undefined;
  Search: undefined;
  Chats: undefined;
  Saved: undefined;
  Profile: undefined;
};

export type SellerTabParamList = {
  Dashboard: undefined;
  Properties: undefined;
  Leads: undefined;
  SellerChats: undefined;
  Account: undefined;
};

export type RootScreenProps<T extends keyof RootStackParamList> = NativeStackScreenProps<RootStackParamList, T>;
