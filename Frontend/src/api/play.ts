import { endpoints } from "./endpoints"; import { request } from "./client"; import type { Answer, Question, SubmitAnswersRequest } from "./types";
export const getLapQuestions = (pin: string, lap: number) => request<Question[]>(endpoints.lap(pin, lap), {}, "participant");
export const submitAnswers = (pin: string, answers: Answer[]) => request<void>(endpoints.answers(pin), { method: "POST", body: JSON.stringify({ answers } satisfies SubmitAnswersRequest) }, "participant");
