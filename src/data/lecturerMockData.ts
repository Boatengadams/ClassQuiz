export type LecturerQuestion = {
  id: string;
  text: string;
  options: [string, string, string, string];
  correct: "A" | "B" | "C" | "D" | "";
  topic: string;
  seconds: number;
  lap: number;
};

export type LecturerQuiz = {
  id: string;
  title: string;
  status: "Draft" | "Ready";
  defaultSeconds: number;
  laps: number;
  lastEdited: string;
  questions: LecturerQuestion[];
  joinMode: "nickname" | "index";
};

const questions: LecturerQuestion[] = [
  { id: "q1", text: "Which organelle is known as the powerhouse of the cell?", options: ["Mitochondrion", "Nucleus", "Ribosome", "Cell wall"], correct: "A", topic: "Cell structure", seconds: 20, lap: 1 },
  { id: "q2", text: "What process moves water across a selectively permeable membrane?", options: ["Osmosis", "Respiration", "Translation", "Photosynthesis"], correct: "A", topic: "Cell transport", seconds: 20, lap: 1 },
  { id: "q3", text: "Which statement is part of cell theory?", options: ["Cells come from existing cells", "All cells have walls", "Cells are not living", "All cells are identical"], correct: "A", topic: "Cell theory", seconds: 30, lap: 1 },
  { id: "q4", text: "What controls movement into and out of a cell?", options: ["Cell membrane", "Nucleolus", "Chromosome", "Cytoplasm"], correct: "A", topic: "Cell structure", seconds: 15, lap: 1 },
  { id: "q5", text: "Where does photosynthesis primarily take place?", options: ["Chloroplast", "Lysosome", "Golgi body", "Centriole"], correct: "A", topic: "Photosynthesis", seconds: 20, lap: 2 },
  { id: "q6", text: "What molecule carries genetic instructions?", options: ["DNA", "ATP", "Glucose", "Water"], correct: "A", topic: "Genetics", seconds: 20, lap: 2 },
  { id: "q7", text: "What is the purpose of mitosis?", options: ["Create similar daughter cells", "Exchange gases", "Digest nutrients", "Create ATP directly"], correct: "A", topic: "Cell division", seconds: 30, lap: 2 },
  { id: "q8", text: "Which molecule is the cell’s immediate energy source?", options: ["ATP", "DNA", "RNA", "Cellulose"], correct: "A", topic: "Cell energy", seconds: 15, lap: 2 },
];

export const LecturerMockData: LecturerQuiz[] = [
  { id: "cell-biology", title: "Cell Biology Challenge", status: "Ready", defaultSeconds: 20, laps: 2, lastEdited: "Today, 10:42", questions, joinMode: "index" },
  { id: "genetics-review", title: "Genetics Review", status: "Draft", defaultSeconds: 20, laps: 2, lastEdited: "Yesterday", questions: questions.slice(4, 7), joinMode: "nickname" },
  { id: "ecology-101", title: "Ecology 101", status: "Ready", defaultSeconds: 30, laps: 1, lastEdited: "3 days ago", questions: questions.slice(0, 4), joinMode: "nickname" },
  { id: "lab-safety", title: "Laboratory Safety", status: "Ready", defaultSeconds: 15, laps: 1, lastEdited: "Last week", questions: questions.slice(0, 3), joinMode: "index" },
  { id: "exam-practice", title: "Final Exam Practice", status: "Draft", defaultSeconds: 30, laps: 3, lastEdited: "2 weeks ago", questions: questions.slice(0, 6), joinMode: "index" },
];
