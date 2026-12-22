export type AiInputModality = 'TEXT' | 'IMAGE' | 'AUDIO';
export type AiModelConfig = {
  code: string;
  modelName: string;
  maxInputTokens: number;
  maxOutputTokens: number;
  inputModalities: AiInputModality[];
  imageInputTokenReserve: number;
  audioInputTokenReserve: number;
  enabled: boolean;
};
export type AiManagedModel = AiModelConfig & { versionNo: string; createdAt: string; updatedAt: string };
export type AiModelRevision = AiManagedModel & { action: 'CREATE' | 'UPDATE' | 'ENABLE' | 'DISABLE'; actorId: string; occurredAt: string };
export type AiDeploymentModel = Omit<AiModelConfig, 'enabled'>;
export type UpdateAiModelPayload = Omit<AiModelConfig, 'code'> & { expectedVersionNo: string };
