import {
  Baby,
  BadgePercent,
  Banknote,
  Briefcase,
  Car,
  CreditCard,
  Gift,
  GraduationCap,
  HeartHandshake,
  HeartPulse,
  Receipt,
  ShieldCheck,
  ShoppingBag,
  ShoppingCart,
  Sparkles,
  TrendingUp,
  Utensils,
  Wallet,
} from 'lucide-react';
import { CATEGORIES } from '../constants/nyachat';

export function CategoryIcon({
  category,
  className = 'h-4 w-4',
}: {
  category: string;
  className?: string;
}) {
  switch (category) {
    case CATEGORIES.GROCERIES:
      return <ShoppingCart className={className} />;
    case CATEGORIES.FOOD:
      return <Utensils className={className} />;
    case CATEGORIES.UTILITIES:
      return <Receipt className={className} />;
    case CATEGORIES.KIDS:
      return <Baby className={className} />;
    case CATEGORIES.TRANSPORT:
      return <Car className={className} />;
    case CATEGORIES.HEALTH:
      return <HeartPulse className={className} />;
    case CATEGORIES.ENTERTAINMENT:
      return <ShoppingBag className={className} />;
    case CATEGORIES.DEBT:
      return <CreditCard className={className} />;
    case CATEGORIES.EDUCATION:
      return <GraduationCap className={className} />;
    case CATEGORIES.SOCIAL:
      return <HeartHandshake className={className} />;
    case CATEGORIES.INSURANCE:
      return <ShieldCheck className={className} />;
    case CATEGORIES.SALARY:
      return <Banknote className={className} />;
    case CATEGORIES.BONUS:
      return <Sparkles className={className} />;
    case CATEGORIES.BUSINESS:
      return <Briefcase className={className} />;
    case CATEGORIES.INVESTMENT:
      return <TrendingUp className={className} />;
    case CATEGORIES.GIFT:
      return <Gift className={className} />;
    case CATEGORIES.CASHBACK:
      return <BadgePercent className={className} />;
    default:
      return <Wallet className={className} />;
  }
}
