import ClassQuizLogo from "../components/ClassQuizLogo";

const NAME = "Class Quiz";

/**
 * The branded splash (from the prototype, 103bbb6): the logo with its orbit and pulse, then the name letter by letter.
 * Shown while the student entry checks the sign-in. Nothing moves under reduced motion.
 */
export default function Splash() {
  return (
    <div className="student-layout">
      <main className="student-column">
        <div className="student-content">
          <div className="loading-screen" role="status" aria-label="Loading Class Quiz">
            <div className="splash-logo-stage" aria-hidden="true">
              <span className="splash-orbit">
                <i />
                <i />
              </span>
              <span className="app-mark splash-app-mark">
                <ClassQuizLogo />
              </span>
              <span className="splash-pulse" />
            </div>
            <p className="splash-app-name" aria-hidden="true">
              <span>
                {NAME.split("").map((letter, index) => (
                  <span key={`${letter}-${index}`} style={{ animationDelay: `${index * 70}ms` }}>
                    {letter === " " ? " " : letter}
                  </span>
                ))}
              </span>
            </p>
          </div>
        </div>
      </main>
    </div>
  );
}
