/**
 * Firestore Security Rules test suite for NOVA MUSIC (nova-broadcast).
 *
 * Run against the Firebase Local Emulator Suite (requires Java 11+, firebase-tools,
 * and @firebase/rules-unit-testing):
 *
 *   npm i -D @firebase/rules-unit-testing
 *   firebase emulators:exec --only firestore --project nova-broadcast "node firestore.rules.test.mjs"
 */
import assert from "node:assert/strict";
import fs from "node:fs";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
} from "firebase/firestore";

const PROJECT_ID = "nova-broadcast";
const OWNER_UID = "4XapogvLpaghQ8DZLEPZkRRHf6E2";
const OTHER_UID = "otherUserUid_987654321";

const MANUAL_PRO_DOC = {
  uid: OWNER_UID,
  isPro: true,
  permanent: true,
  plan: "permanent",
  provider: "manual",
  subscriptionStatus: "active",
  expiresAtEpochMs: null,
  paypalSubscriptionId: null,
};

async function run() {
  const testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: fs.readFileSync("firestore.rules", "utf8"),
    },
  });

  try {
    // Seed documents with security rules bypassed (simulates Admin SDK / Console writes)
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await setDoc(doc(db, `users/${OWNER_UID}`), MANUAL_PRO_DOC);
      await setDoc(doc(db, `users/${OTHER_UID}`), {
        uid: OTHER_UID,
        isPro: false,
        permanent: false,
        plan: "free",
        provider: "manual",
        subscriptionStatus: "none",
        expiresAtEpochMs: null,
      });
      await setDoc(doc(db, `users/${OWNER_UID}/private/entitlement`), {
        ...MANUAL_PRO_DOC,
        tier: "PRO",
        status: "active",
        accessType: "lifetime",
        source: "manual",
        serverVerified: true,
      });
      await setDoc(doc(db, `users/${OWNER_UID}/private/favorites`), {
        uid: OWNER_UID,
        songIds: ["track_1"],
        updatedAtEpochMs: Date.now(),
      });
      await setDoc(doc(db, "paypalSubscriptions/I-TEST-001"), { uid: OWNER_UID });
      await setDoc(doc(db, "playPurchaseTokens/hash_001"), { uid: OWNER_UID });
    });

    const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    const anonDb = testEnv.unauthenticatedContext().firestore();

    // 1. Owner CAN read their own /users/{uid} and /users/{uid}/private/entitlement
    const ownerUserSnap = await assertSucceeds(getDoc(doc(ownerDb, `users/${OWNER_UID}`)));
    assert.equal(ownerUserSnap.data()?.isPro, true);
    assert.equal(ownerUserSnap.data()?.permanent, true);
    assert.equal(ownerUserSnap.data()?.provider, "manual");
    assert.equal(ownerUserSnap.data()?.plan, "permanent");
    assert.equal(ownerUserSnap.data()?.subscriptionStatus, "active");
    assert.equal(ownerUserSnap.data()?.expiresAtEpochMs, null);

    await assertSucceeds(getDoc(doc(ownerDb, `users/${OWNER_UID}/private/entitlement`)));

    // 2. Owner CAN read a non-existent entitlement doc (returns exists == false, no denial)
    const missingSnap = await assertSucceeds(
      getDoc(doc(otherDb, `users/${OTHER_UID}/private/entitlement`))
    );
    assert.equal(missingSnap.exists(), false);

    // 3. Cross-user reads MUST FAIL
    await assertFails(getDoc(doc(otherDb, `users/${OWNER_UID}`)));
    await assertFails(getDoc(doc(otherDb, `users/${OWNER_UID}/private/entitlement`)));
    await assertFails(getDoc(doc(ownerDb, `users/${OTHER_UID}`)));

    // 4. Unauthenticated reads MUST FAIL
    await assertFails(getDoc(doc(anonDb, `users/${OWNER_UID}`)));
    await assertFails(getDoc(doc(anonDb, `users/${OWNER_UID}/private/entitlement`)));

    // 5. Collection listing MUST FAIL
    await assertFails(getDocs(collection(ownerDb, "users")));

    // 6. Client writes (create, update, delete) on entitlement paths MUST FAIL
    await assertFails(
      setDoc(doc(otherDb, `users/${OTHER_UID}`), {
        uid: OTHER_UID,
        isPro: true,
        permanent: true,
        plan: "permanent",
        provider: "manual",
        subscriptionStatus: "active",
      })
    );
    await assertFails(updateDoc(doc(ownerDb, `users/${OWNER_UID}`), { isPro: false }));
    await assertFails(deleteDoc(doc(ownerDb, `users/${OWNER_UID}`)));
    await assertFails(
      setDoc(doc(otherDb, `users/${OTHER_UID}/private/entitlement`), {
        uid: OTHER_UID,
        isPro: true,
        tier: "PRO",
        status: "active",
      })
    );
    await assertFails(
      updateDoc(doc(ownerDb, `users/${OWNER_UID}/private/entitlement`), { isPro: false })
    );
    await assertFails(deleteDoc(doc(ownerDb, `users/${OWNER_UID}/private/entitlement`)));

    // 7. Embedded mismatched uid field MUST FAIL read even at owner path
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), `users/${OTHER_UID}/private/entitlement`), {
        uid: OWNER_UID,
        isPro: true,
      });
    });
    await assertFails(getDoc(doc(otherDb, `users/${OTHER_UID}/private/entitlement`)));

    // 8. Server-only collections MUST FAIL client reads & writes
    await assertFails(getDoc(doc(ownerDb, "paypalSubscriptions/I-TEST-001")));
    await assertFails(getDoc(doc(ownerDb, "playPurchaseTokens/hash_001")));
    await assertFails(getDoc(doc(ownerDb, "unknownCollection/doc1")));

    // 9. Unrelated owner rules remain intact (favorites)
    await assertSucceeds(getDoc(doc(ownerDb, `users/${OWNER_UID}/private/favorites`)));
    await assertFails(getDoc(doc(otherDb, `users/${OWNER_UID}/private/favorites`)));

    // 10. totalListeningMinutes on /users/{uid}/private/profile
    const profileRef = doc(ownerDb, `users/${OWNER_UID}/private/profile`);
    const now = Date.now();
    await assertSucceeds(
      setDoc(profileRef, {
        uid: OWNER_UID,
        displayName: "Nova Listener",
        email: "listener@example.com",
        photoUrl: "",
        createdAtEpochMs: now - 10_000,
        updatedAtEpochMs: now,
        totalListeningMinutes: 42,
      })
    );
    // Monotonic increase succeeds
    await assertSucceeds(
      updateDoc(profileRef, { totalListeningMinutes: 45, updatedAtEpochMs: now + 1000 })
    );
    // Unrelated profile edit preserves totalListeningMinutes and succeeds
    await assertSucceeds(
      updateDoc(profileRef, { displayName: "Updated Listener", updatedAtEpochMs: now + 2000 })
    );
    // Decrement, negative, non-int, and oversized values MUST FAIL
    await assertFails(
      updateDoc(profileRef, { totalListeningMinutes: 40, updatedAtEpochMs: now + 3000 })
    );
    await assertFails(
      updateDoc(profileRef, { totalListeningMinutes: -1, updatedAtEpochMs: now + 3000 })
    );
    await assertFails(
      updateDoc(profileRef, { totalListeningMinutes: 50.5, updatedAtEpochMs: now + 3000 })
    );
    await assertFails(
      updateDoc(profileRef, { totalListeningMinutes: 100000001, updatedAtEpochMs: now + 3000 })
    );
    // Cross-user read & write on profile MUST FAIL
    await assertFails(getDoc(doc(otherDb, `users/${OWNER_UID}/private/profile`)));
    await assertFails(
      updateDoc(doc(otherDb, `users/${OWNER_UID}/private/profile`), {
        totalListeningMinutes: 99,
        updatedAtEpochMs: now + 4000,
      })
    );

    console.log("All NOVA MUSIC Firestore security rules tests passed.");
  } finally {
    await testEnv.cleanup();
  }
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
