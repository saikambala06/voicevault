export class ApiError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export const badRequest = (message) => new ApiError(400, 'bad_request', message);
export const notFound = (message = 'Not found') => new ApiError(404, 'not_found', message);

/** Turns the MongoDB failures people actually hit during setup into plain instructions. */
export function explainMongoError(err) {
  const text = `${err?.name} ${err?.message} ${err?.cause?.message ?? ''}`;

  if (/over your space quota|quota exceeded|OutOfDiskSpace/i.test(text)) {
    return new ApiError(507, 'storage_full', 'Your MongoDB storage is full. Delete some files or upgrade the cluster in MongoDB Atlas.');
  }
  if (/bad auth|authentication failed|AuthenticationFailed/i.test(text)) {
    return new ApiError(503, 'db_auth', 'MongoDB rejected the username or password in MONGODB_URI.');
  }
  if (/MongoParseError|Invalid scheme|must be escaped|Invalid connection string/i.test(text)) {
    return new ApiError(503, 'db_bad_uri', 'MONGODB_URI is not a valid connection string. Copy it again from MongoDB Atlas > Connect > Drivers.');
  }
  if (/querySrv|ENOTFOUND|EAI_AGAIN/i.test(text)) {
    return new ApiError(503, 'db_host', 'The cluster address in MONGODB_URI was not found. Check it, and check the cluster is not paused.');
  }
  if (/MongoServerSelectionError|MongoNetwork|ECONNREFUSED|timed out/i.test(text)) {
    return new ApiError(503, 'db_unreachable', 'MongoDB did not answer. In Atlas, open Network Access and allow 0.0.0.0/0, and check the cluster is not paused.');
  }
  return null;
}
