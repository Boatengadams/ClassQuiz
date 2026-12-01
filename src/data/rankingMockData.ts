export type RankingRowData = {
  rank: number;
  name: string;
  score: string;
  time: string;
};

export type ReviewQuestion = {
  id: string;
  number: number;
  topic: string;
  text: string;
  answer: string | null;
  correctAnswer: string;
  explanation: string;
  correct: boolean | null;
};

export const RankingMockData = {
  studentCount: 487,
  signedInStudent: {
    name: "Alex L.",
    laps: [
      { rank: 4, correct: 3, total: 3, time: "24.8 s", change: 2 },
      { rank: 12, correct: 5, total: 6, time: "58.4 s", change: -1 },
    ],
    final: { rank: 12, previousRank: 14, correct: 5, total: 6, time: "58.4 s", change: 2 },
  },
  topTen: [
    { rank: 1, name: "Maya K.", score: "6/6", time: "41.2 s" },
    { rank: 2, name: "Jonah P.", score: "6/6", time: "43.9 s" },
    { rank: 3, name: "Lina M.", score: "6/6", time: "45.1 s" },
    { rank: 4, name: "Tariq S.", score: "6/6", time: "47.6 s" },
    { rank: 5, name: "Nora B.", score: "6/6", time: "49.0 s" },
    { rank: 6, name: "Eli R.", score: "5/6", time: "46.4 s" },
    { rank: 7, name: "Sofia T.", score: "5/6", time: "48.7 s" },
    { rank: 8, name: "Noah D.", score: "5/6", time: "50.2 s" },
    { rank: 9, name: "Amara J.", score: "5/6", time: "53.8 s" },
    { rank: 10, name: "Leo C.", score: "5/6", time: "55.1 s" },
  ] satisfies RankingRowData[],
  reviews: [
    {
      id: "review-1",
      number: 1,
      topic: "Cell structure",
      text: "Which organelle is known as the powerhouse of the cell?",
      answer: "Mitochondrion",
      correctAnswer: "Mitochondrion",
      explanation: "Mitochondria convert energy from nutrients into ATP, the molecule cells use to power many essential processes.",
      correct: true,
    },
    {
      id: "review-2",
      number: 2,
      topic: "Cell transport",
      text: "What process moves water across a selectively permeable membrane?",
      answer: "Respiration",
      correctAnswer: "Osmosis",
      explanation: "Osmosis is the passive movement of water from an area with more available water to an area with less available water across a selectively permeable membrane.",
      correct: false,
    },
    {
      id: "review-3",
      number: 3,
      topic: "Cell theory",
      text: "Which statement best describes why cells are considered the fundamental unit of life?",
      answer: null,
      correctAnswer: "All living things are composed of one or more cells",
      explanation: "Cell theory states that all living organisms are composed of cells, the cell is the basic unit of life, and cells arise from existing cells.",
      correct: null,
    },
    {
      id: "review-4",
      number: 4,
      topic: "Photosynthesis",
      text: "Where does photosynthesis primarily take place in plant cells?",
      answer: "Chloroplasts",
      correctAnswer: "Chloroplasts",
      explanation: "Chloroplasts contain chlorophyll and the internal membrane systems needed to capture light energy. During the light-dependent reactions, chlorophyll absorbs light and helps generate energy-rich molecules. The cell then uses those molecules during the Calvin cycle to build sugars from carbon dioxide. This division of work makes the chloroplast the main site of photosynthesis in plants.",
      correct: true,
    },
    {
      id: "review-5",
      number: 5,
      topic: "Genetics",
      text: "What molecule carries genetic instructions in most living organisms?",
      answer: "DNA",
      correctAnswer: "DNA",
      explanation: "DNA stores inherited instructions in its nucleotide sequence and provides templates used to make RNA and proteins.",
      correct: true,
    },
    {
      id: "review-6",
      number: 6,
      topic: "Cell division",
      text: "What is the main purpose of mitosis?",
      answer: "To exchange gases",
      correctAnswer: "To produce two genetically similar daughter cells",
      explanation: "Mitosis separates duplicated chromosomes so each new daughter cell receives a matching set.",
      correct: false,
    },
  ] satisfies ReviewQuestion[],
};
