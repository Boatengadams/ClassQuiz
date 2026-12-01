export type MockQuestion = {
  id: string;
  topic: string;
  text: string;
  options: [string, string, string, string];
};

export type MockLap = {
  id: string;
  topic: string;
  questions: MockQuestion[];
};

export const mockQuizData: MockLap[] = [
  {
    id: "lap-1",
    topic: "Cell foundations",
    questions: [
      {
        id: "cell-1",
        topic: "Cell structure",
        text: "Which organelle is known as the powerhouse of the cell?",
        options: ["Mitochondrion", "Nucleus", "Ribosome", "Cell wall"],
      },
      {
        id: "cell-2",
        topic: "Cell transport",
        text: "What process moves water across a selectively permeable membrane?",
        options: ["Osmosis", "Respiration", "Translation", "Photosynthesis"],
      },
      {
        id: "cell-3",
        topic: "Cell theory",
        text: "Which statement best describes why cells are considered the fundamental unit of life across organisms, from single-celled bacteria to complex multicellular plants and animals?",
        options: [
          "All living things are composed of one or more cells, and essential life processes occur within cells",
          "Every cell has exactly the same structure and performs the same specialized function",
          "Cells can only exist when they are directly connected to other cells in a tissue",
          "Only cells containing a nucleus can grow, respond to their environment, and reproduce",
        ],
      },
    ],
  },
  {
    id: "lap-2",
    topic: "Energy and genetics",
    questions: [
      {
        id: "energy-1",
        topic: "Photosynthesis",
        text: "Where does photosynthesis primarily take place in plant cells?",
        options: ["Chloroplasts", "Lysosomes", "Golgi bodies", "Centrioles"],
      },
      {
        id: "energy-2",
        topic: "Genetics",
        text: "What molecule carries genetic instructions in most living organisms?",
        options: ["DNA", "ATP", "Glucose", "Water"],
      },
      {
        id: "energy-3",
        topic: "Cell division",
        text: "What is the main purpose of mitosis?",
        options: ["To produce two genetically similar daughter cells", "To exchange gases", "To digest nutrients", "To create energy directly"],
      },
    ],
  },
];
