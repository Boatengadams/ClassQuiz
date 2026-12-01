import { endpoints } from "./endpoints"; import { request } from "./client"; import type { Quiz, CreateQuizRequest } from "./types";
export const listQuizzes = () => request<Quiz[]>(endpoints.quizzes);
export const getQuiz = (id: string) => request<Quiz>(endpoints.quiz(id));
export const createQuiz = (body: CreateQuizRequest) => request<Quiz>(endpoints.quizzes, { method: "POST", body: JSON.stringify(body) });
export const updateQuiz = (id: string, body: Partial<Quiz>) => request<Quiz>(endpoints.quiz(id), { method: "PUT", body: JSON.stringify(body) });
export const deleteQuiz = (id: string) => request<void>(endpoints.quiz(id), { method: "DELETE" });
