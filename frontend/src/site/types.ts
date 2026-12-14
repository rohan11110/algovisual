// Shapes returned by the AlgoTrack API (backend-java/api: account and profile packages).

export type Platform = 'leetcode' | 'codeforces';

export interface Me {
  email: string;
  username: string;
  displayName: string;
  joinedAt: string;
}

export interface Level {
  name: string;
  solved: number;
  /** How many problems of this level the platform has, where known. */
  total: number | null;
}

export interface RatingPoint {
  /** Epoch seconds. */
  time: number;
  rating: number;
  contest: string;
  rank: number | null;
}

export interface Contest {
  rating: number | null;
  maxRating: number | null;
  title: string | null;
  attended: number;
  globalRanking: number | null;
  topPercentage: number | null;
  history: RatingPoint[];
}

export interface PlatformStats {
  platform: Platform;
  handle: string;
  profileUrl: string;
  avatarUrl: string | null;
  solved: number;
  levels: Level[];
  contest: Contest | null;
  /** yyyy-mm-dd (UTC) → submissions, last 365 days. */
  calendar: Record<string, number>;
  topics: Record<string, number>;
  badges: { name: string; icon: string | null }[];
  ranking: number | null;
  fetchedAt: string;
}

export interface PlatformView {
  platform: Platform;
  handle: string;
  syncedAt: string | null;
  syncError: string | null;
  stats: PlatformStats | null;
}

export interface Profile {
  username: string;
  displayName: string;
  joinedAt: string;
  supportedPlatforms: Platform[];
  platforms: PlatformView[];
}

export const PLATFORM_LABEL: Record<Platform, string> = { leetcode: 'LeetCode', codeforces: 'Codeforces' };

// ---- Question tracker (backend-java/api: tracker package) ----

export type Difficulty = 'Easy' | 'Medium' | 'Hard';

export interface SheetSummary {
  id: string;
  title: string;
  description: string;
  problems: number;
}

export interface ProblemRow {
  slug: string;
  number: number;
  title: string;
  difficulty: Difficulty;
  topics: string[];
  /** The problem on LeetCode: statements are not copied here. */
  url: string;
}

export interface Sheet {
  id: string;
  title: string;
  description: string;
  sections: { title: string; problems: ProblemRow[] }[];
}

export interface ProblemDetail extends ProblemRow {
  /** LeetCode's empty Java starter code. */
  template: string;
  /** The first example's input, one value per line. */
  exampleInput: string;
  sheet: string;
  section: string;
}

export interface Progress {
  solved: boolean;
  solvedAt: string | null;
  /** How it was ticked: by hand, or from LeetCode's recent accepted submissions. */
  source: 'manual' | 'leetcode' | null;
  revisit: boolean;
  note: string | null;
  hasCode: boolean;
  /** Only when one problem is asked for. */
  code: string | null;
  updatedAt: string | null;
}

export interface ProgressUpdate {
  solved?: boolean;
  revisit?: boolean;
  /** An empty string clears it. */
  note?: string;
  code?: string;
}
