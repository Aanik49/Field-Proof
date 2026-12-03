package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class FieldProofRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val random = SecureRandom()

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun generateAlphanumeric(length: Int): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(length) {
            repeat(length) { append(chars[random.nextInt(chars.length)]) }
        }
    }

    suspend fun ensureUserProfile(
        displayName: String,
        email: String,
        roleLabel: String = "Field Lead"
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid)
            docPath = ref.path
            val existing = ref.get().await()
            val cleanName = displayName.trim().ifBlank { "Field Specialist" }.take(80)
            val cleanEmail = email.trim().ifBlank { "user@fieldproof.local" }.take(120)
            val cleanRole = roleLabel.trim().take(60)
            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to cleanName,
                    "email" to cleanEmail,
                    "defaultRoleLabel" to cleanRole,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.set(payload).await()
            } else {
                ref.update(
                    mapOf(
                        "displayName" to cleanName,
                        "email" to cleanEmail,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeProjects(userId: String): Flow<List<TeamProject>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "projects"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TeamProject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeEvidencePhotos(userId: String): Flow<List<SyncedEvidenceItem>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "evidence_photos"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        val photo = doc.toObject(
                            EvidencePhoto::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                        photo?.let {
                            SyncedEvidenceItem(
                                photo = it,
                                pendingCloudSync = doc.metadata.hasPendingWrites()
                            )
                        }
                    }.sortedByDescending { it.photo.verifiedUtcMillis }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createTeamProject(
        name: String,
        clientName: String,
        siteLocation: String,
        defaultJoinRole: ProjectRole = ProjectRole.CREW
    ): Result<String> {
        var docPath = "projects"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(100)
            val cleanClient = clientName.trim().take(100)
            val cleanSite = siteLocation.trim().take(160)
            require(cleanName.isNotEmpty()) { "Project name is required." }
            require(cleanClient.isNotEmpty()) { "Client name is required." }
            require(cleanSite.isNotEmpty()) { "Site location is required." }

            val projectRef = db.collection("projects").document()
            docPath = projectRef.path
            val inviteCode = "FP${generateAlphanumeric(6)}"
            val shareToken = generateAlphanumeric(16)
            val joinRole = if (defaultJoinRole == ProjectRole.INSPECTOR) {
                ProjectRole.INSPECTOR.name
            } else {
                ProjectRole.CREW.name
            }

            val projectPayload = mapOf(
                "ownerId" to uid,
                "name" to cleanName,
                "clientName" to cleanClient,
                "siteLocation" to cleanSite,
                "inviteCode" to inviteCode,
                "shareToken" to shareToken,
                "status" to ProjectStatus.ACTIVE.name,
                "memberUids" to listOf(uid),
                "memberRoles" to mapOf(uid to ProjectRole.ADMIN.name),
                "photoCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            projectRef.set(projectPayload).await()

            val inviteRef = db.collection("project_invites").document(inviteCode)
            docPath = inviteRef.path
            val invitePayload = mapOf(
                "projectId" to projectRef.id,
                "ownerId" to uid,
                "projectName" to cleanName,
                "clientName" to cleanClient,
                "defaultRole" to joinRole,
                "createdAt" to FieldValue.serverTimestamp()
            )
            inviteRef.set(invitePayload).await()

            Result.success(projectRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun joinTeamProjectByCode(rawCode: String): Result<String> {
        val code = rawCode.trim().uppercase()
        var docPath = "project_invites/$code"
        return try {
            val uid = requireUserId()
            require(code.length in 6..16 && code.all { it.isLetterOrDigit() }) {
                "Enter a valid 8-character Teamspace invite code."
            }
            val inviteSnap = db.collection("project_invites").document(code).get().await()
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException("Invite code not found."))
            }
            val invite = inviteSnap.toObject(
                ProjectInvite::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Invalid invite record."))

            val roleToAssign = if (invite.defaultRole == ProjectRole.INSPECTOR.name) {
                ProjectRole.INSPECTOR.name
            } else {
                ProjectRole.CREW.name
            }
            val projectRef = db.collection("projects").document(invite.projectId)
            docPath = projectRef.path
            projectRef.update(
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "memberRoles.$uid" to roleToAssign,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(invite.projectName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMemberRole(
        project: TeamProject,
        targetUid: String,
        newRole: ProjectRole
    ): Result<Unit> {
        val docPath = "projects/${project.id}"
        return try {
            val uid = requireUserId()
            require(project.id.isNotBlank()) { "Invalid project ID." }
            require(project.roleFor(uid) == ProjectRole.ADMIN) { "Only Admins can modify roles." }
            require(targetUid != project.ownerId) { "Owner must remain Admin." }
            val updatedRoles = project.memberRoles.toMutableMap().apply {
                put(targetUid, newRole.name)
            }
            db.collection("projects").document(project.id).update(
                mapOf(
                    "memberRoles" to updatedRoles,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProjectStatus(
        projectId: String,
        status: ProjectStatus
    ): Result<Unit> {
        val docPath = "projects/$projectId"
        return try {
            requireUserId()
            require(projectId.isNotBlank()) { "Invalid project ID." }
            db.collection("projects").document(projectId).update(
                mapOf(
                    "status" to status.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveEvidencePhoto(
        photo: EvidencePhoto,
        project: TeamProject
    ): Result<String> {
        var docPath = "evidence_photos"
        return try {
            val uid = requireUserId()
            val role = project.roleFor(uid)
            require(role == ProjectRole.ADMIN || role == ProjectRole.CREW) {
                "Inspectors have read-only access to this Teamspace."
            }
            val photoRef = db.collection("evidence_photos").document()
            docPath = photoRef.path
            val members = (project.memberUids + uid).distinct().take(50)

            val payload = mapOf(
                "photoCode" to photo.photoCode.take(32),
                "userId" to uid,
                "photographerName" to photo.photographerName.ifBlank { "Field Crew" }.take(80),
                "projectId" to project.id,
                "projectName" to project.name.take(100),
                "clientName" to project.clientName.take(100),
                "memberUids" to members,
                "phase" to photo.phaseEnum().name,
                "assetType" to photo.assetEnum().name,
                "notes" to photo.notes.take(500),
                "latitude" to photo.latitude.coerceIn(-90.0, 90.0),
                "longitude" to photo.longitude.coerceIn(-180.0, 180.0),
                "altitudeMeters" to photo.altitudeMeters.coerceIn(-1000.0, 20000.0),
                "gpsAccuracyMeters" to photo.gpsAccuracyMeters.coerceIn(0.0, 100000.0),
                "streetAddress" to photo.streetAddress.take(250),
                "verifiedUtcMillis" to photo.verifiedUtcMillis.coerceAtLeast(0L),
                "timeSource" to photo.timeSourceEnum().name,
                "deviceClockDriftMs" to photo.deviceClockDriftMs.coerceIn(-86_400_000_000L, 86_400_000_000L),
                "isoValue" to photo.isoValue.coerceIn(0, 409600),
                "shutterNanos" to photo.shutterNanos.coerceIn(0L, 60_000_000_000L),
                "evCompensation" to photo.evCompensation.coerceIn(-48, 48),
                "whiteBalanceKelvin" to photo.whiteBalanceKelvin.coerceIn(1500, 15000),
                "rawCaptured" to photo.rawCaptured,
                "rawFilePath" to photo.rawFilePath.take(300),
                "localFilePath" to photo.localFilePath.take(300),
                "sha256Hash" to photo.sha256Hash,
                "thumbnailBase64" to photo.thumbnailBase64.take(250_000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            // Fire write; when offline Firestore persists locally and auto-syncs upon reconnect
            photoRef.set(payload)

            // Increment project counter if project is ACTIVE
            if (project.statusEnum() == ProjectStatus.ACTIVE) {
                db.collection("projects").document(project.id).update(
                    mapOf(
                        "photoCount" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            Result.success(photoRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateEvidenceAnnotation(
        photoId: String,
        notes: String,
        phase: WorkPhase,
        assetType: AssetType
    ): Result<Unit> {
        val docPath = "evidence_photos/$photoId"
        return try {
            requireUserId()
            require(photoId.isNotBlank()) { "Photo ID required." }
            db.collection("evidence_photos").document(photoId).update(
                mapOf(
                    "notes" to notes.trim().take(500),
                    "phase" to phase.name,
                    "assetType" to assetType.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteEvidencePhoto(photoId: String): Result<Unit> {
        val docPath = "evidence_photos/$photoId"
        return try {
            requireUserId()
            require(photoId.isNotBlank()) { "Photo ID required." }
            db.collection("evidence_photos").document(photoId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
