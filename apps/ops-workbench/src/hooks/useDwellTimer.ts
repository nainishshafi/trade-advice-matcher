"use client";

import { useCallback, useEffect, useRef, useState } from "react";

export interface DwellTimerState {
  /** Total active dwell time on the current case in milliseconds. */
  caseDwellMs: number;
  /** Currently focused field name for per-field dwell tracking. */
  activeField: string | null;
  setActiveField: (fieldName: string | null) => void;
  getCaseDwellMs: () => number;
  getFieldDwellMs: (fieldName: string) => number;
  resetTimer: () => void;
}

/**
 * Tracks active operator dwell time (`dwell_time_ms`) per trade case and per field.
 * Automatically pauses accumulation when the tab is hidden or window loses focus
 * so rubber-stamping detection reflects genuine human review time (FR-6.3, FR-7.4).
 */
export function useDwellTimer(caseId: string): DwellTimerState {
  const [caseDwellMs, setCaseDwellMs] = useState(0);
  const [activeField, setActiveFieldState] = useState<string | null>(null);

  const accumulatedCaseMsRef = useRef(0);
  const lastReportedSecRef = useRef(0);
  const fieldDwellMapRef = useRef<Map<string, number>>(new Map());
  const activeFieldRef = useRef<string | null>(null);
  const lastTickRef = useRef<number | null>(null);

  const flushElapsed = useCallback(() => {
    if (lastTickRef.current === null) return;
    const now = Date.now();
    const delta = Math.max(0, now - lastTickRef.current);
    lastTickRef.current = now;

    accumulatedCaseMsRef.current += delta;
    const currentSec = Math.floor(accumulatedCaseMsRef.current / 1000);
    if (currentSec !== lastReportedSecRef.current) {
      lastReportedSecRef.current = currentSec;
      setCaseDwellMs(accumulatedCaseMsRef.current);
    }

    if (activeFieldRef.current) {
      const prev = fieldDwellMapRef.current.get(activeFieldRef.current) ?? 0;
      fieldDwellMapRef.current.set(activeFieldRef.current, prev + delta);
    }
  }, []);

  const setActiveField = useCallback(
    (fieldName: string | null) => {
      flushElapsed();
      activeFieldRef.current = fieldName;
      setActiveFieldState(fieldName);
    },
    [flushElapsed],
  );

  const resetTimer = useCallback(() => {
    accumulatedCaseMsRef.current = 0;
    lastReportedSecRef.current = 0;
    fieldDwellMapRef.current.clear();
    activeFieldRef.current = null;
    const isActive =
      typeof document === "undefined" ||
      (document.visibilityState !== "hidden" && document.hasFocus());
    lastTickRef.current = isActive ? Date.now() : null;
    setCaseDwellMs(0);
    setActiveFieldState(null);
  }, []);

  useEffect(() => {
    resetTimer();

    const handleVisibilityOrFocus = () => {
      const isVisible = typeof document === "undefined" || document.visibilityState === "visible";
      const hasFocus = typeof document === "undefined" || document.hasFocus();
      if (isVisible && hasFocus) {
        if (lastTickRef.current === null) {
          lastTickRef.current = Date.now();
        }
      } else {
        flushElapsed();
        lastTickRef.current = null;
      }
    };

    const interval = setInterval(() => {
      if (lastTickRef.current !== null) {
        flushElapsed();
      }
    }, 500);

    if (typeof document !== "undefined") {
      document.addEventListener("visibilitychange", handleVisibilityOrFocus);
      window.addEventListener("focus", handleVisibilityOrFocus);
      window.addEventListener("blur", handleVisibilityOrFocus);
    }

    return () => {
      clearInterval(interval);
      if (typeof document !== "undefined") {
        document.removeEventListener("visibilitychange", handleVisibilityOrFocus);
        window.removeEventListener("focus", handleVisibilityOrFocus);
        window.removeEventListener("blur", handleVisibilityOrFocus);
      }
    };
  }, [caseId, flushElapsed, resetTimer]);

  const getCaseDwellMs = useCallback(() => {
    flushElapsed();
    return accumulatedCaseMsRef.current;
  }, [flushElapsed]);

  const getFieldDwellMs = useCallback(
    (fieldName: string) => {
      flushElapsed();
      return fieldDwellMapRef.current.get(fieldName) ?? 0;
    },
    [flushElapsed],
  );

  return {
    caseDwellMs,
    activeField,
    setActiveField,
    getCaseDwellMs,
    getFieldDwellMs,
    resetTimer,
  };
}
