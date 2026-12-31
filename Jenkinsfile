pipeline {
    agent any

    options {
        disableConcurrentBuilds()
        timeout(time: 90, unit: 'MINUTES')
    }

    environment {
        BOT_HOME    = '/home/sanjai'
        RESUME_NAME = 'Sanjai_P_Java_Full_Stack_Developer.pdf'
    }

    stages {
        stage('Checkout') {
            steps { checkout scm }
        }

        stage('Verify Environment') {
            steps {
                sh 'java -version'
                sh 'mvn -version'
                sh 'google-chrome --version'
                sh 'which xvfb-run'
                sh 'curl -sf http://localhost:11434/api/tags > /dev/null || (echo "Ollama is not running" && exit 1)'
            }
        }

        stage('Compile') {
            steps { sh 'mvn clean compile' }
        }

        stage('Run Naukri Bots') {
            steps {
                withCredentials([
                    usernamePassword(credentialsId: 'naukri-login', usernameVariable: 'NAUKRI_USER', passwordVariable: 'NAUKRI_PASS'),
                    file(credentialsId: 'bot-profile', variable: 'PROFILE_SRC'),
                    file(credentialsId: 'resume-pdf', variable: 'RESUME_SRC')
                ]) {
                    sh '''
                        cp "$PROFILE_SRC" profile
                        cp "$RESUME_SRC" "$WORKSPACE/$RESUME_NAME"
                        rm -f "$BOT_HOME/naukri-bot-profile/SingletonLock"
                        RESUME_PATH="$WORKSPACE/$RESUME_NAME" \
                        xvfb-run -a --server-args="-screen 0 1920x1080x24" \
                            mvn exec:java -Dexec.mainClass=com.automation.main.NaukriRunner
                    '''
                }
            }
        }
    }

    post {
        success { echo 'Naukri automation completed successfully!' }
        failure { echo 'Naukri automation failed!' }
        always {
            archiveArtifacts artifacts: '*.log, *.png', allowEmptyArchive: true
            sh 'rm -f profile "$RESUME_NAME"'
            echo 'Jenkins pipeline execution finished.'
        }
    }
}