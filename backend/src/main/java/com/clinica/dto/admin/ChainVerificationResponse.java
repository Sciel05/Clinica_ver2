package com.clinica.dto.admin;

/**
 * firstBrokenId and reason are null when the chain is intact. unkeyed counts the rows from before hashes were keyed;
 * checkpointRowId is the checkpoint compared against, or null.
 */
public record ChainVerificationResponse(boolean valid, long checked, long unkeyed, Long checkpointRowId,
                                        Long firstBrokenId, String reason) {
}
